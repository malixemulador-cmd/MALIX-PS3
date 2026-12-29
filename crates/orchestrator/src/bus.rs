//! Barramento de mensagens entre o orquestrador e um núcleo (PPU, SPU ou GPU).
//! Usa canais da std, sem dependências externas, para manter o núcleo enxuto.

use std::sync::mpsc::{channel, Receiver, Sender};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Message {
    Start,
    Pause,
    Resume,
    Shutdown,
    /// Sinal de progresso de um núcleo (ex.: ciclos executados).
    Heartbeat { core: CoreId, cycles: u64 },
    /// Valor enviado pelo orquestrador à mailbox de entrada de um SPU.
    ToCore(u32),
    /// Valor escrito pelo núcleo na sua mailbox de saída.
    FromCore { core: CoreId, value: u32 },
    /// Comando de desenho enviado à GPU.
    GpuCmd(malix_gpu::Command),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CoreId {
    Ppu,
    Spu(u8),
    Gpu,
}

/// Lado do orquestrador: envia comandos a um núcleo e recebe os sinais dele.
pub struct CoreHandle {
    pub id: CoreId,
    pub commands: Sender<Message>,
    pub signals: Receiver<Message>,
}

/// Lado do núcleo: recebe comandos do orquestrador e envia sinais de volta.
pub struct CoreEndpoint {
    pub id: CoreId,
    pub commands: Receiver<Message>,
    pub signals: Sender<Message>,
}

/// Cria o par de canais de um núcleo.
pub fn link(id: CoreId) -> (CoreHandle, CoreEndpoint) {
    let (cmd_tx, cmd_rx) = channel();
    let (sig_tx, sig_rx) = channel();
    (
        CoreHandle { id, commands: cmd_tx, signals: sig_rx },
        CoreEndpoint { id, commands: cmd_rx, signals: sig_tx },
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn heartbeat_chega_ao_orquestrador() {
        let (handle, endpoint) = link(CoreId::Ppu);
        endpoint
            .signals
            .send(Message::Heartbeat { core: CoreId::Ppu, cycles: 42 })
            .unwrap();
        assert_eq!(
            handle.signals.recv().unwrap(),
            Message::Heartbeat { core: CoreId::Ppu, cycles: 42 }
        );
    }

    #[test]
    fn comando_chega_ao_nucleo() {
        let (handle, endpoint) = link(CoreId::Gpu);
        handle.commands.send(Message::Start).unwrap();
        assert_eq!(endpoint.commands.recv().unwrap(), Message::Start);
    }
}
