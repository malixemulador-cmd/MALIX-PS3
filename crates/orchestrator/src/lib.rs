//! Orquestrador do MALIX-PS3: ciclo de vida da emulação e comunicação com os núcleos.

pub mod bus;
pub mod gpu_port;
pub mod machine;
pub mod spu_port;
pub mod state;

pub use bus::{link, CoreEndpoint, CoreHandle, CoreId, Message};
pub use state::{Event, State, TransitionError};

/// Orquestrador: mantém o estado global e o controle dos núcleos.
pub struct Orchestrator {
    state: State,
    cores: Vec<CoreHandle>,
}

impl Orchestrator {
    pub fn new() -> Self {
        Self { state: State::Idle, cores: Vec::new() }
    }

    pub fn state(&self) -> State {
        self.state
    }

    /// Registra um núcleo e devolve o lado que ele deve usar.
    pub fn register(&mut self, id: CoreId) -> CoreEndpoint {
        let (handle, endpoint) = link(id);
        self.cores.push(handle);
        endpoint
    }

    /// Lado do orquestrador de um núcleo já registrado.
    pub fn handle(&self, id: CoreId) -> Option<&CoreHandle> {
        self.cores.iter().find(|h| h.id == id)
    }

    /// Aplica um evento ao estado global e propaga o comando aos núcleos.
    pub fn dispatch(&mut self, event: Event) -> Result<State, TransitionError> {
        let next = self.state.next(event)?;
        let msg = match event {
            Event::LoadRequested => None,
            Event::LoadFinished => Some(Message::Start),
            Event::Pause => Some(Message::Pause),
            Event::Resume => Some(Message::Resume),
            Event::Stop => Some(Message::Shutdown),
        };
        if let Some(msg) = msg {
            for core in &self.cores {
                // Um núcleo já encerrado não deve derrubar o orquestrador.
                let _ = core.commands.send(msg.clone());
            }
        }
        self.state = next;
        Ok(next)
    }
}

impl Default for Orchestrator {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dispatch_propaga_start_aos_nucleos() {
        let mut orch = Orchestrator::new();
        let ppu = orch.register(CoreId::Ppu);
        orch.dispatch(Event::LoadRequested).unwrap();
        orch.dispatch(Event::LoadFinished).unwrap();
        assert_eq!(orch.state(), State::Running);
        assert_eq!(ppu.commands.recv().unwrap(), Message::Start);
    }
}
