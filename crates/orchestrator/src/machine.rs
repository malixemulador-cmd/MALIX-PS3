//! Agendamento em rodadas: PPU, SPU e GPU avançam juntos, com o orquestrador
//! encaminhando comandos e sinais pelo barramento.
//!
//! A PPU fala com a GPU por uma janela de memória (`GPU_FIFO_ADDR`). Escritas nela não
//! chegam à RAM: são decodificadas em comandos da GPU, no protocolo abaixo:
//!   1 seguido de uma palavra de cor  => SetClearColor
//!   2                                 => Clear
//!   3                                 => Present
//!   4 seguido de três palavras:       => FillRect
//!        posição (x << 16 | y), tamanho (w << 16 | h), cor

use std::collections::VecDeque;
use std::time::Instant;

use malix_gpu::{Command, Gpu};
use malix_lv2::Lv2;
use malix_ppu::{FlatMemory, Memory, Ppu, StepError as PpuStepError};
use malix_spu::{Spu, StepError as SpuStepError, Step};

use crate::bus::{CoreEndpoint, CoreId};
use crate::gpu_port::GpuPort;
use crate::spu_port::SpuPort;
use crate::Orchestrator;

/// Endereço da janela de comandos da GPU, fora da RAM.
pub const GPU_FIFO_ADDR: u64 = 0x7000_0000;
/// Endereço do estado do controle: duas palavras, só leitura para a PPU.
/// Palavra 0 (botões, bit 0 = menos significativo): 0 SELECT, 1 L3, 2 R3, 3 START,
/// 4 CIMA, 5 DIREITA, 6 BAIXO, 7 ESQUERDA, 8 L2, 9 R2, 10 L1, 11 R1, 12 TRIÂNGULO,
/// 13 CÍRCULO, 14 X, 15 QUADRADO. ATENÇÃO: convenção interna, a confirmar com o pad real.
/// Palavra 1 (analógicos): lx<<24 | ly<<16 | rx<<8 | ry, cada um de 0 a 255 (centro 128).
pub const PAD_ADDR: u64 = 0x7100_0000;

/// Bits da palavra de botões do controle. A tabela é a mesma do `PadInput.kt` no app Android;
/// o teste `bits_do_pad_batem_com_o_kotlin` garante que os dois lados continuam iguais.
pub mod pad {
    pub const SELECT: u32 = 1 << 0;
    pub const L3: u32 = 1 << 1;
    pub const R3: u32 = 1 << 2;
    pub const START: u32 = 1 << 3;
    pub const UP: u32 = 1 << 4;
    pub const RIGHT: u32 = 1 << 5;
    pub const DOWN: u32 = 1 << 6;
    pub const LEFT: u32 = 1 << 7;
    pub const L2: u32 = 1 << 8;
    pub const R2: u32 = 1 << 9;
    pub const L1: u32 = 1 << 10;
    pub const R1: u32 = 1 << 11;
    pub const TRIANGLE: u32 = 1 << 12;
    pub const CIRCLE: u32 = 1 << 13;
    pub const CROSS: u32 = 1 << 14;
    pub const SQUARE: u32 = 1 << 15;
}

/// nop do SPU (op11 = 0x201).
const SPU_NOP: u32 = 0x4020_0000;

const FIFO_SET_CLEAR_COLOR: u32 = 1;
const FIFO_CLEAR: u32 = 2;
const FIFO_PRESENT: u32 = 3;
const FIFO_FILL_RECT: u32 = 4;

#[derive(Debug, PartialEq, Eq)]
pub enum MachineError {
    Ppu(PpuStepError),
    Spu(SpuStepError),
    /// Palavra desconhecida escrita na janela de comandos da GPU.
    GpuFifo(u32),
    /// Acesso da PPU fora da RAM e das janelas mapeadas. O endereço vem do programa.
    MemoryFault(u64),
}

/// Memória da PPU: RAM plana, janela de comandos da GPU e estado do controle.
pub struct PpuMemory {
    ram: FlatMemory,
    /// Estado do controle: [botões, analógicos]. Atualizado pelo orquestrador.
    pad: [u32; 2],
    /// Primeiro acesso inválido da rodada, para virar erro no agendador.
    /// `Cell` porque as leituras usam `&self`.
    oob: std::cell::Cell<Option<u64>>,
    gpu_out: VecDeque<Command>,
    /// Comando parcial da FIFO: código e argumentos já recebidos.
    kind: u32,
    args: Vec<u32>,
    need: usize,
    fault: Option<u32>,
}

impl PpuMemory {
    pub fn new(size: usize) -> Self {
        Self {
            ram: FlatMemory::new(size),
            pad: [0; 2],
            oob: std::cell::Cell::new(None),
            gpu_out: VecDeque::new(),
            kind: 0,
            args: Vec::new(),
            need: 0,
            fault: None,
        }
    }

    fn fifo_write(&mut self, value: u32) {
        if self.need == 0 {
            match value {
                FIFO_SET_CLEAR_COLOR => {
                    self.kind = value;
                    self.need = 1;
                }
                FIFO_CLEAR => self.gpu_out.push_back(Command::Clear),
                FIFO_PRESENT => self.gpu_out.push_back(Command::Present),
                FIFO_FILL_RECT => {
                    self.kind = value;
                    self.need = 3;
                }
                other => self.fault = Some(other),
            }
            return;
        }
        self.args.push(value);
        self.need -= 1;
        if self.need > 0 {
            return;
        }
        let args = std::mem::take(&mut self.args);
        let cmd = match self.kind {
            FIFO_SET_CLEAR_COLOR => Command::SetClearColor(args[0]),
            _ => Command::FillRect {
                x: args[0] >> 16,
                y: args[0] & 0xffff,
                w: args[1] >> 16,
                h: args[1] & 0xffff,
                color: args[2],
            },
        };
        self.gpu_out.push_back(cmd);
    }
}

impl PpuMemory {
    /// Verifica se [addr, addr + n) cabe na RAM. Se não couber, registra a falha.
    fn in_ram(&self, addr: u64, n: u64) -> bool {
        let ok = addr.checked_add(n).is_some_and(|end| end <= self.ram.size());
        if !ok && self.oob.get().is_none() {
            self.oob.set(Some(addr));
        }
        ok
    }

    fn pad_word(&self, addr: u64) -> Option<u32> {
        match addr {
            a if a == PAD_ADDR => Some(self.pad[0]),
            a if a == PAD_ADDR + 4 => Some(self.pad[1]),
            _ => None,
        }
    }

    /// Atualiza o estado do controle visto pela PPU.
    pub fn set_pad(&mut self, buttons: u32, sticks: u32) {
        self.pad = [buttons, sticks];
    }
}

impl Memory for PpuMemory {
    fn size(&self) -> u64 {
        self.ram.size()
    }
    fn read_u8(&self, addr: u64) -> u8 {
        if addr == GPU_FIFO_ADDR || self.pad_word(addr & !3).is_some() {
            return 0;
        }
        if !self.in_ram(addr, 1) {
            return 0;
        }
        self.ram.read_u8(addr)
    }
    fn read_u16(&self, addr: u64) -> u16 {
        if addr == GPU_FIFO_ADDR || self.pad_word(addr & !3).is_some() {
            return 0;
        }
        if !self.in_ram(addr, 2) {
            return 0;
        }
        self.ram.read_u16(addr)
    }
    fn read_u32(&self, addr: u64) -> u32 {
        if let Some(w) = self.pad_word(addr) {
            return w;
        }
        if addr == GPU_FIFO_ADDR {
            return 0;
        }
        if !self.in_ram(addr, 4) {
            return 0;
        }
        self.ram.read_u32(addr)
    }
    fn write_u8(&mut self, addr: u64, value: u8) {
        if addr != GPU_FIFO_ADDR && self.in_ram(addr, 1) {
            self.ram.write_u8(addr, value);
        }
    }
    fn write_u16(&mut self, addr: u64, value: u16) {
        if addr != GPU_FIFO_ADDR && self.in_ram(addr, 2) {
            self.ram.write_u16(addr, value);
        }
    }
    fn write_u32(&mut self, addr: u64, value: u32) {
        if addr == GPU_FIFO_ADDR {
            self.fifo_write(value);
        } else if self.in_ram(addr, 4) {
            self.ram.write_u32(addr, value);
        }
    }
}

/// Contadores acumulados do agendador. Tempos são em nanossegundos de parede.
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct Stats {
    pub rounds: u64,
    pub ppu_steps: u64,
    pub spu_steps: u64,
    pub spu_stalls: u64,
    pub gpu_commands: u64,
    pub ppu_nanos: u64,
    pub spu_nanos: u64,
    pub gpu_nanos: u64,
}

pub struct Machine {
    stats: Stats,
    pub orch: Orchestrator,
    pub ppu: Ppu,
    pub ppu_mem: PpuMemory,
    /// Camada de sistema: resolve as chamadas `sc` da PPU.
    pub lv2: Lv2,
    pub spu: Spu,
    spu_port: SpuPort,
    spu_ep: CoreEndpoint,
    pub gpu: Gpu,
    gpu_ep: CoreEndpoint,
}

impl Machine {
    /// Cria a máquina com PPU em `entry`, RAM de `mem_size` bytes, um SPU e uma GPU.
    pub fn new(entry: u64, mem_size: usize, gpu: Gpu) -> Self {
        let mut orch = Orchestrator::new();
        let spu_ep = orch.register(CoreId::Spu(0));
        let gpu_ep = orch.register(CoreId::Gpu);
        // LS começa preenchida com nop: um SPU sem programa fica ocioso, sem erro.
        let mut spu = Spu::new(0);
        for word in spu.ls.chunks_exact_mut(4) {
            word.copy_from_slice(&SPU_NOP.to_be_bytes());
        }
        Self {
            stats: Stats::default(),
            orch,
            ppu: Ppu::new(entry),
            ppu_mem: PpuMemory::new(mem_size),
            lv2: Lv2::new(1),
            spu,
            spu_port: SpuPort::new(),
            spu_ep,
            gpu,
            gpu_ep,
        }
    }

    /// Atualiza o estado do controle que a PPU lê em `PAD_ADDR`.
    pub fn set_pad(&mut self, buttons: u32, sticks: u32) {
        self.ppu_mem.set_pad(buttons, sticks);
    }

    /// Contadores acumulados até agora.
    pub fn stats(&self) -> Stats {
        self.stats
    }

    /// Uma rodada: entrega comandos, executa um passo de cada núcleo e processa a GPU.
    pub fn round(&mut self) -> Result<(), MachineError> {
        self.stats.rounds += 1;

        let t = Instant::now();
        self.spu_port.tick(&mut self.spu, &self.spu_ep);
        self.stats.gpu_commands += GpuPort::tick(&mut self.gpu, &self.gpu_ep) as u64;
        self.stats.gpu_nanos += t.elapsed().as_nanos() as u64;

        let t = Instant::now();
        self.ppu.step(&mut self.ppu_mem).map_err(MachineError::Ppu)?;
        self.stats.ppu_steps += 1;
        self.stats.ppu_nanos += t.elapsed().as_nanos() as u64;
        if self.ppu.syscall_pending {
            self.ppu.syscall_pending = false;
            // Convenção: número em r0, argumentos em r3..r10, resultado em r3.
            let number = self.ppu.gpr[0];
            let mut args = [0u64; 8];
            args.copy_from_slice(&self.ppu.gpr[3..11]);
            self.ppu.gpr[3] = self.lv2.dispatch(number, args, &mut self.ppu_mem);
        }
        if let Some(addr) = self.ppu_mem.oob.take() {
            return Err(MachineError::MemoryFault(addr));
        }
        if let Some(word) = self.ppu_mem.fault.take() {
            return Err(MachineError::GpuFifo(word));
        }
        for cmd in self.ppu_mem.gpu_out.drain(..) {
            self.gpu.push(cmd);
        }

        let t = Instant::now();
        match self.spu.step().map_err(MachineError::Spu)? {
            Step::Executed => self.stats.spu_steps += 1,
            Step::Stalled => self.stats.spu_stalls += 1,
        }
        self.spu_port.tick(&mut self.spu, &self.spu_ep);
        self.stats.spu_nanos += t.elapsed().as_nanos() as u64;

        let t = Instant::now();
        self.stats.gpu_commands += GpuPort::tick(&mut self.gpu, &self.gpu_ep) as u64;
        self.stats.gpu_nanos += t.elapsed().as_nanos() as u64;
        Ok(())
    }

    /// Executa até `n` rodadas, parando no primeiro erro de núcleo ou quando o processo sair.
    pub fn run(&mut self, n: usize) -> Result<(), MachineError> {
        for _ in 0..n {
            if self.lv2.exit_code().is_some() {
                break;
            }
            self.round()?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bus::Message;

    const ORI_NOP: u32 = 0x6000_0000; // ori r0, r0, 0

    fn rdch(rt: u32, ch: u32) -> u32 {
        (0x00d << 21) | (ch << 7) | rt
    }
    fn wrch(ch: u32, rt: u32) -> u32 {
        (0x10d << 21) | (ch << 7) | rt
    }
    fn addi(rd: u32, ra: u32, simm: i16) -> u32 {
        (14 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
    }
    fn addis(rd: u32, ra: u32, simm: i16) -> u32 {
        (15 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
    }
    /// stw rS, d(rA)
    fn stw(rs: u32, ra: u32, d: i16) -> u32 {
        (36 << 26) | (rs << 21) | (ra << 16) | (d as u16 as u32)
    }

    fn fill_ppu(m: &mut Machine, program: &[u32]) {
        for i in 0..(m.ppu_mem.ram.bytes_len() / 4) {
            let w = program.get(i).copied().unwrap_or(ORI_NOP);
            m.ppu_mem.write_u32(4 * i as u64, w);
        }
    }

    #[test]
    fn rodadas_levam_comandos_a_gpu_e_valores_ao_spu() {
        let mut m = Machine::new(0, 4096, Gpu::new(4, 2));
        fill_ppu(&mut m, &[]);
        // SPU: lê a mailbox de entrada e devolve o valor pela de saída.
        let prog = [rdch(3, malix_spu::CH_IN_MBOX), wrch(malix_spu::CH_OUT_MBOX, 3)];
        for i in 0..16 {
            let w = prog.get(i).copied().unwrap_or(SPU_NOP);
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
    fn ppu_desenha_pela_janela_da_gpu() {
        let mut m = Machine::new(0, 4096, Gpu::new(4, 2));
        // r3 = GPU_FIFO_ADDR; cada stw envia uma palavra à fila.
        let program = [
            addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16),
            addi(4, 0, FIFO_SET_CLEAR_COLOR as i16),
            stw(4, 3, 0),
            addi(5, 0, 0x7fff),
            stw(5, 3, 0),
            addi(4, 0, FIFO_CLEAR as i16),
            stw(4, 3, 0),
            addi(4, 0, FIFO_PRESENT as i16),
            stw(4, 3, 0),
        ];
        fill_ppu(&mut m, &program);

        m.run(program.len() + 2).unwrap();

        assert_eq!(m.gpu.pixel(0, 0), Some(0x0000_7fff));
        assert_eq!(m.gpu.presented_frames(), 1);
    }

    #[test]
    fn ppu_desenha_retangulo_pela_janela_da_gpu() {
        let mut m = Machine::new(0, 4096, Gpu::new(4, 2));
        let program = [
            addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16), // r3 = janela da GPU
            addi(4, 0, FIFO_FILL_RECT as i16),
            stw(4, 3, 0),
            addi(5, 0, 0), // posição (0, 0)
            stw(5, 3, 0),
            addis(6, 0, 2), // tamanho 2 x 1: (2 << 16) | 1
            addi(6, 6, 1),
            stw(6, 3, 0),
            addi(7, 0, 0x55), // cor
            stw(7, 3, 0),
            addi(4, 0, FIFO_PRESENT as i16),
            stw(4, 3, 0),
        ];
        fill_ppu(&mut m, &program);
        m.run(program.len() + 2).unwrap();
        assert_eq!(m.gpu.pixel(0, 0), Some(0x55));
        assert_eq!(m.gpu.pixel(1, 0), Some(0x55));
        assert_eq!(m.gpu.pixel(2, 0), Some(0));
        assert_eq!(m.gpu.presented_frames(), 1);
    }

    #[test]
    fn palavra_desconhecida_na_janela_da_gpu_e_erro() {
        let mut m = Machine::new(0, 4096, Gpu::new(2, 2));
        let program = [addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16), addi(4, 0, 99), stw(4, 3, 0)];
        fill_ppu(&mut m, &program);
        assert_eq!(m.run(3), Err(MachineError::GpuFifo(99)));
    }

    #[test]
    fn contadores_registram_rodadas_e_travamentos_do_spu() {
        let mut m = Machine::new(0, 4096, Gpu::new(2, 2));
        fill_ppu(&mut m, &[]);
        // Sem mail, o SPU trava em rdch a cada rodada.
        m.spu.ls[0..4].copy_from_slice(&rdch(3, malix_spu::CH_IN_MBOX).to_be_bytes());
        m.run(5).unwrap();
        let st = m.stats();
        assert_eq!(st.rounds, 5);
        assert_eq!(st.ppu_steps, 5);
        assert_eq!(st.spu_stalls, 5);
        assert_eq!(st.spu_steps, 0);
    }

    #[test]
    fn contadores_contam_comandos_da_gpu() {
        let mut m = Machine::new(0, 4096, Gpu::new(4, 2));
        let program = [
            addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16),
            addi(4, 0, FIFO_CLEAR as i16),
            stw(4, 3, 0),
            addi(4, 0, FIFO_PRESENT as i16),
            stw(4, 3, 0),
        ];
        fill_ppu(&mut m, &program);
        m.run(program.len() + 2).unwrap();
        assert_eq!(m.stats().gpu_commands, 2);
    }

    /// Modelo de referência do protocolo: preenchimento completo, sem otimizações.
    struct RefModel {
        w: usize,
        h: usize,
        clear: u32,
        back: Vec<u32>,
        front: Vec<u32>,
    }

    impl RefModel {
        fn new(w: usize, h: usize) -> Self {
            Self { w, h, clear: 0xff00_0000, back: vec![0; w * h], front: vec![0; w * h] }
        }
        fn apply(&mut self, cmd: Command) {
            match cmd {
                Command::SetClearColor(c) => self.clear = c,
                Command::Clear => self.back.fill(self.clear),
                Command::Present => std::mem::swap(&mut self.front, &mut self.back),
                Command::FillRect { x, y, w, h, color } => {
                    let (x, y, w, h) = (x as usize, y as usize, w as usize, h as usize);
                    for row in y..(y + h).min(self.h) {
                        for col in x..(x + w).min(self.w) {
                            self.back[row * self.w + col] = color;
                        }
                    }
                }
            }
        }
    }

    struct Lcg(u64);
    impl Lcg {
        fn next(&mut self, bound: u64) -> u64 {
            self.0 = self.0.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
            (self.0 >> 33) % bound
        }
    }

    /// Codifica um comando no protocolo da FIFO da PPU.
    fn encode(cmd: Command) -> Vec<u32> {
        match cmd {
            Command::SetClearColor(c) => vec![FIFO_SET_CLEAR_COLOR, c],
            Command::Clear => vec![FIFO_CLEAR],
            Command::Present => vec![FIFO_PRESENT],
            Command::FillRect { x, y, w, h, color } => {
                vec![FIFO_FILL_RECT, (x << 16) | y, (w << 16) | h, color]
            }
        }
    }

    /// Roda `ops` comandos válidos pela FIFO e compara a tela com o modelo a cada Present.
    fn fuzz_fifo(w: usize, h: usize, seed: u64, ops: usize) {
        const CORES: [u32; 4] = [0xff00_0000, 0xff11_1111, 0xff22_2222, 0xff33_3333];
        let mut rng = Lcg(seed);
        let mut mem = PpuMemory::new(64);
        let mut gpu = Gpu::new(w, h);
        let mut model = RefModel::new(w, h);
        let mut frames = 0u64;
        for step in 0..ops {
            let cmd = match rng.next(10) {
                0 => Command::SetClearColor(CORES[rng.next(4) as usize]),
                1 | 2 => Command::Clear,
                3 => Command::Present,
                _ => Command::FillRect {
                    x: rng.next(w as u64 + 4) as u32,
                    y: rng.next(h as u64 + 4) as u32,
                    w: rng.next(w as u64 + 4) as u32,
                    h: rng.next(h as u64 + 4) as u32,
                    color: CORES[rng.next(4) as usize],
                },
            };
            for word in encode(cmd) {
                mem.write_u32(GPU_FIFO_ADDR, word);
            }
            for c in mem.gpu_out.drain(..) {
                gpu.push(c);
            }
            gpu.process();
            model.apply(cmd);
            assert!(mem.fault.is_none());
            if matches!(cmd, Command::Present) {
                frames += 1;
                assert_eq!(gpu.front(), &model.front[..], "tela divergiu no passo {step} ({cmd:?})");
            }
        }
        assert_eq!(gpu.presented_frames(), frames);
    }

    #[test]
    fn fifo_bate_com_modelo_de_referencia() {
        for &(w, h) in &[(13usize, 9usize), (32, 16)] {
            for seed in 1..=2u64 {
                fuzz_fifo(w, h, seed * 104729 + w as u64, 2000);
            }
        }
    }

    /// Teste pesado: muitas sementes e comandos. Rodar com:
    /// `cargo test --release -p malix-orchestrator -- --ignored`
    #[test]
    #[ignore]
    fn fifo_bate_com_modelo_de_referencia_pesado() {
        for &(w, h) in &[(7usize, 5usize), (64, 32), (128, 72)] {
            for seed in 1..=8u64 {
                fuzz_fifo(w, h, seed * 7919 + w as u64, 100_000);
            }
        }
    }

    #[test]
    fn palavra_invalida_na_fifo_fica_registrada_como_falha() {
        let mut mem = PpuMemory::new(64);
        mem.write_u32(GPU_FIFO_ADDR, 42);
        assert_eq!(mem.fault, Some(42));
        assert!(mem.gpu_out.is_empty());
    }

    #[test]
    fn programa_escreve_no_terminal_e_sai_pela_lv2() {
        let mut m = Machine::new(0, 4096, Gpu::new(2, 2));
        let program = [
            addi(4, 0, 0x800), // r4 = endereço do texto
            addi(5, 0, 2),     // r5 = tamanho
            addi(3, 0, 0),     // r3 = canal
            addi(0, 0, 403),   // r0 = SYS_TTY_WRITE
            0x4400_0002,       // sc
            addi(3, 0, 0),     // código de saída 0
            addi(0, 0, 22),    // r0 = SYS_PROCESS_EXIT
            0x4400_0002,       // sc
        ];
        fill_ppu(&mut m, &program);
        m.ppu_mem.write_u8(0x800, b'o');
        m.ppu_mem.write_u8(0x801, b'k');
        m.run(100).unwrap();
        assert_eq!(m.lv2.output(), b"ok");
        assert_eq!(m.lv2.exit_code(), Some(0));
        // A execução para ao sair, sem gastar as 100 rodadas pedidas.
        assert!(m.stats().rounds < 100);
    }

    #[test]
    fn ppu_le_o_estado_do_controle() {
        let mut m = Machine::new(0, 4096, Gpu::new(2, 2));
        let lwz = |rd: u32, ra: u32, d: u32| (32 << 26) | (rd << 21) | (ra << 16) | d;
        let program = [
            addis(3, 0, (PAD_ADDR >> 16) as i16), // r3 = PAD_ADDR
            lwz(4, 3, 0),                         // r4 = botões
            lwz(5, 3, 4),                         // r5 = analógicos
        ];
        fill_ppu(&mut m, &program);
        m.set_pad(0x4000, 0x8080_8080);
        m.run(3).unwrap();
        assert_eq!(m.ppu.gpr[4], 0x4000);
        assert_eq!(m.ppu.gpr[5], 0x8080_8080);
    }

    #[test]
    fn acesso_fora_da_ram_vira_erro_sem_panico() {
        let mut m = Machine::new(0, 64, Gpu::new(2, 2));
        // lwz r4, 0(r3) com r3 = 0x1000, fora da RAM de 64 bytes.
        let program = [
            addis(3, 0, 0),
            addi(3, 3, 0x1000),
            (32 << 26) | (4 << 21) | (3 << 16),
        ];
        fill_ppu(&mut m, &program);
        assert_eq!(m.run(3), Err(MachineError::MemoryFault(0x1000)));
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

#[cfg(test)]
mod pad_sync_tests {
    use super::pad;

    /// Código-fonte do PadInput.kt, lido em tempo de compilação.
    const PAD_KOTLIN: &str =
        include_str!("../../../android/app/src/main/java/com/malix/ps3/PadInput.kt");

    /// Extrai o valor de `const val NOME = 1 shl N` do Kotlin.
    fn bit_kotlin(nome: &str) -> u32 {
        let marcador = format!("const val {nome} = 1 shl ");
        let inicio = PAD_KOTLIN
            .find(&marcador)
            .unwrap_or_else(|| panic!("{nome} ausente no PadInput.kt"))
            + marcador.len();
        let digitos: String = PAD_KOTLIN[inicio..]
            .chars()
            .take_while(|c| c.is_ascii_digit())
            .collect();
        1u32 << digitos.parse::<u32>().unwrap()
    }

    #[test]
    fn bits_do_pad_batem_com_o_kotlin() {
        let pares = [
            ("SELECT", pad::SELECT), ("L3", pad::L3), ("R3", pad::R3), ("START", pad::START),
            ("UP", pad::UP), ("RIGHT", pad::RIGHT), ("DOWN", pad::DOWN), ("LEFT", pad::LEFT),
            ("L2", pad::L2), ("R2", pad::R2), ("L1", pad::L1), ("R1", pad::R1),
            ("TRIANGLE", pad::TRIANGLE), ("CIRCLE", pad::CIRCLE), ("CROSS", pad::CROSS),
            ("SQUARE", pad::SQUARE),
        ];
        for (nome, rust) in pares {
            assert_eq!(bit_kotlin(nome), rust, "divergência no bit de {nome}");
        }
    }
}
