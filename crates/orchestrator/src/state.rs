//! Máquina de estados do ciclo de vida da emulação.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum State {
    Idle,
    Loading,
    Running,
    Paused,
    Stopped,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Event {
    LoadRequested,
    LoadFinished,
    Pause,
    Resume,
    Stop,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TransitionError {
    pub from: State,
    pub event: Event,
}

impl State {
    /// Aplica um evento e devolve o novo estado, ou erro se a transição não é válida.
    pub fn next(self, event: Event) -> Result<State, TransitionError> {
        use Event::*;
        use State::*;
        match (self, event) {
            (Idle | Stopped, LoadRequested) => Ok(Loading),
            (Loading, LoadFinished) => Ok(Running),
            (Running, Pause) => Ok(Paused),
            (Paused, Resume) => Ok(Running),
            (Running | Paused | Loading, Stop) => Ok(Stopped),
            (from, event) => Err(TransitionError { from, event }),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ciclo_completo() {
        let s = State::Idle
            .next(Event::LoadRequested).unwrap()
            .next(Event::LoadFinished).unwrap()
            .next(Event::Pause).unwrap()
            .next(Event::Resume).unwrap()
            .next(Event::Stop).unwrap();
        assert_eq!(s, State::Stopped);
    }

    #[test]
    fn transicao_invalida_e_rejeitada() {
        assert!(State::Idle.next(Event::Pause).is_err());
        assert!(State::Stopped.next(Event::Resume).is_err());
    }
}
