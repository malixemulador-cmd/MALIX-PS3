//! Ponte entre as mailboxes de um SPU e o barramento do orquestrador.
//! O orquestrador envia `Message::ToCore` e recebe `Message::FromCore`, sem que o
//! núcleo SPU conheça o barramento.

use std::collections::VecDeque;

use malix_spu::{Spu, IN_MBOX_DEPTH};

use crate::bus::{CoreEndpoint, Message};

pub struct SpuPort {
    /// Valores que chegaram do orquestrador mas ainda não cabem na mailbox de entrada.
    pending: VecDeque<u32>,
}

impl SpuPort {
    pub fn new() -> Self {
        Self { pending: VecDeque::new() }
    }

    /// Move os dados entre o barramento e as mailboxes do SPU. Deve ser chamado a cada passo.
    pub fn tick(&mut self, spu: &mut Spu, endpoint: &CoreEndpoint) {
        while let Ok(msg) = endpoint.commands.try_recv() {
            if let Message::ToCore(v) = msg {
                self.pending.push_back(v);
            }
        }
        while spu.in_mbox.len() < IN_MBOX_DEPTH {
            match self.pending.pop_front() {
                Some(v) => spu.in_mbox.push_back(v),
                None => break,
            }
        }
        while let Some(value) = spu.out_mbox.pop_front() {
            // Se o orquestrador já encerrou o canal, o valor é descartado.
            let _ = endpoint.signals.send(Message::FromCore { core: endpoint.id, value });
        }
    }
}

impl Default for SpuPort {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bus::CoreId;
    use malix_spu::Spu;

    fn rdch(rt: u32, ch: u32) -> u32 {
        (0x00d << 21) | (ch << 7) | rt
    }
    fn wrch(ch: u32, rt: u32) -> u32 {
        (0x10d << 21) | (ch << 7) | rt
    }

    #[test]
    fn valor_do_orquestrador_volta_ao_orquestrador_pela_mailbox() {
        // Programa do SPU: lê a mailbox de entrada e devolve o valor pela de saída.
        let mut spu = Spu::new(0);
        let prog = [rdch(3, malix_spu::CH_IN_MBOX), wrch(malix_spu::CH_OUT_MBOX, 3)];
        for (i, w) in prog.iter().enumerate() {
            spu.ls[4 * i..4 * i + 4].copy_from_slice(&w.to_be_bytes());
        }

        let mut orch = crate::Orchestrator::new();
        let endpoint = orch.register(CoreId::Spu(0));
        let handle = orch.handle(CoreId::Spu(0)).unwrap();

        handle.commands.send(Message::ToCore(42)).unwrap();

        let mut port = SpuPort::new();
        for _ in 0..8 {
            port.tick(&mut spu, &endpoint);
            let _ = spu.step();
            port.tick(&mut spu, &endpoint);
        }

        assert_eq!(
            handle.signals.try_recv().unwrap(),
            Message::FromCore { core: CoreId::Spu(0), value: 42 }
        );
    }
}
