//! Agendamento em rodadas: PPU, SPU e GPU avançam juntos, com o orquestrador
//! encaminhando comandos e sinais pelo barramento.

use malix_gpu::Gpu;
use malix_ppu::{FlatMemory, Ppu, StepError as PpuStepError};
use malix_spu::{Spu, StepError as SpuStepError, Step};

use crate::bus::{CoreEndpoint, CoreId};
use crate::gpu_port::GpuPort;
use crate::spu_port::SpuPort;
use crate::Orchestrator;

#[derive(Debug, PartialEq, Eq)]
pub enum MachineError {
    Ppu(PpuStepError),
    Spu(SpuStepError),
}

pub struct Machine {
    pub orch: Orchestrator,
    pub ppu: Ppu,
    pub ppu_mem: FlatMemory,
    pub spu: Spu,
    spu_port: SpuPort,
    spu_ep: CoreEndpoint,
    pub gpu: Gpu,
    gpu_ep: CoreEndpoint,
}

impl Machine {
    /// Cria a máquina com PPU em `entry`, memória de `mem_size` bytes, um SPU e uma GPU.
    pub fn new(entry: u64, mem_size: usize, gpu: Gpu) -> Self {
        let mut orch = Orchestrator::new();
        let spu_ep = orch.register(CoreId::Spu(0));
        let gpu_ep = orch.register(CoreId::Gpu);
        Self {
            orch,
            ppu: Ppu::new(entry),
            ppu_mem: FlatMemory::new(mem_size),
            spu: Spu::new(0),
            spu_port: SpuPort::new(),
            spu_ep,
            gpu,
            gpu_ep,
        }
    }

    /// Uma rodada: entrega comandos, executa um passo de cada núcleo e processa a GPU.
    pub fn round(&mut self) -> Result<(), MachineError> {
        self.spu_port.tick(&mut self.spu, &self.spu_ep);
        GpuPort::tick(&mut self.gpu, &self.gpu_ep);

        self.ppu.step(&mut self.ppu_mem).map_err(MachineError::Ppu)?;
        match self.spu.step().map_err(MachineError::Spu)? {
            Step::Executed | Step::Stalled => {}
        }

        self.spu_port.tick(&mut self.spu, &self.spu_ep);
        GpuPort::tick(&mut self.gpu, &self.gpu_ep);
        Ok(())
    }

    /// Executa `n` rodadas, parando no primeiro erro de núcleo.
    pub fn run(&mut self, n: usize) -> Result<(), MachineError> {
        for _ in 0..n {
            self.round()?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bus::Message;
    use malix_gpu::Command;
    use malix_ppu::Memory;

    const ORI_NOP: u32 = 0x6000_0000; // ori r0, r0, 0

    fn rdch(rt: u32, ch: u32) -> u32 {
        (0x00d << 21) | (ch << 7) | rt
    }
    fn wrch(ch: u32, rt: u32) -> u32 {
        (0x10d << 21) | (ch << 7) | rt
    }

    #[test]
    fn rodadas_levam_comandos_a_gpu_e_valores_ao_spu() {
        let mut m = Machine::new(0, 4096, Gpu::new(4, 2));
        for i in 0..64u64 {
            m.ppu_mem.write_u32(4 * i, ORI_NOP);
        }
        // SPU: lê a mailbox de entrada e devolve o valor pela de saída.
        // Depois do programa, o restante da LS é preenchido com nop (0x40200000).
        let nop: u32 = 0x4020_0000;
        let prog = [rdch(3, malix_spu::CH_IN_MBOX), wrch(malix_spu::CH_OUT_MBOX, 3)];
        for i in 0..16 {
            let w = prog.get(i).copied().unwrap_or(nop);
            m.spu.ls[4 * i..4 * i + 4].copy_from_slice(&w.to_be_bytes());
        }

        let gpu_tx = m.orch.handle(CoreId::Gpu).unwrap().commands.clone();
        let spu_tx = m.orch.handle(CoreId::Spu(0)).unwrap().commands.clone();
        gpu_tx.send(Message::GpuCmd(Command::SetClearColor(0xffab_cdef))).unwrap();
        gpu_tx.send(Message::GpuCmd(Command::Clear)).unwrap();
        gpu_tx.send(Message::GpuCmd(Command::Present)).unwrap();
        spu_tx.send(Message::ToCore(42)).unwrap();

        m.run(8).unwrap();

        assert_eq!(m.gpu.pixel(0, 0), Some(0xffab_cdef));
        let spu_signal = m.orch.handle(CoreId::Spu(0)).unwrap().signals.try_recv().unwrap();
        assert_eq!(spu_signal, Message::FromCore { core: CoreId::Spu(0), value: 42 });
        let gpu_signal = m.orch.handle(CoreId::Gpu).unwrap().signals.try_recv().unwrap();
        assert!(matches!(gpu_signal, Message::Heartbeat { core: CoreId::Gpu, .. }));
    }

    #[test]
    fn erro_de_instrucao_da_ppu_interrompe_a_execucao() {
        // Memória zerada: a PPU encontra a instrução 0x00000000, que não é suportada.
        let mut m = Machine::new(0, 64, Gpu::new(2, 2));
        assert_eq!(
            m.round(),
            Err(MachineError::Ppu(PpuStepError::IllegalInstruction { pc: 0, word: 0 }))
        );
    }
}
