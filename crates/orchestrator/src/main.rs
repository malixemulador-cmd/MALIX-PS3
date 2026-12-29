//! Ponto de entrada de demonstração do orquestrador.
use malix_orchestrator::{Event, Orchestrator};

fn main() {
    let mut orch = Orchestrator::new();
    for ev in [Event::LoadRequested, Event::LoadFinished, Event::Stop] {
        match orch.dispatch(ev) {
            Ok(state) => println!("{ev:?} -> {state:?}"),
            Err(e) => eprintln!("transição inválida: {e:?}"),
        }
    }
}
