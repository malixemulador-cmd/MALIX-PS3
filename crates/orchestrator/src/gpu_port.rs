//! Ponte entre o barramento do orquestrador e a fila de comandos da GPU.

use malix_gpu::Gpu;

use crate::bus::{CoreEndpoint, CoreId, Message};

pub struct GpuPort;

impl GpuPort {
    /// Recebe comandos do barramento, executa a fila da GPU e informa o trabalho feito.
    /// Devolve quantos comandos foram executados neste passo.
    pub fn tick(gpu: &mut Gpu, endpoint: &CoreEndpoint) -> usize {
        while let Ok(msg) = endpoint.commands.try_recv() {
            if let Message::GpuCmd(cmd) = msg {
                gpu.push(cmd);
            }
        }
        let executed = gpu.process();
        if executed > 0 {
            // Sinal de progresso: a unidade é "comandos executados", não ciclos de hardware.
            let _ = endpoint.signals.send(Message::Heartbeat {
                core: CoreId::Gpu,
                cycles: executed as u64,
            });
        }
        executed
    }
}
