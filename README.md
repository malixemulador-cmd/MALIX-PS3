# MALIX-PS3

Emulador experimental de PlayStation 3 para Android de 64 bits, com orquestrador em Rust.

## Estado

Projeto em fase inicial. Hoje o repositório contém:

- `crates/orchestrator`: ciclo de vida, barramento de mensagens, agendador em rodadas e benchmark (`malix-bench`).
- `crates/ppu`: interpretador PowerPC com um subconjunto de instruções.
- `crates/spu`: interpretador SPU com um subconjunto de instruções e mailboxes.
- `crates/gpu`: fila de comandos e framebuffer em software, com protocolo interno.
- `crates/loader`: carregador de ELF64 PPC64 big-endian.
- `crates/android-bridge`: ainda vazio.

**Ainda não roda jogos.** Faltam a maior parte das instruções, a camada de sistema (LV2), o formato SELF e a integração com Android. Veja `docs/ARCHITECTURE.md`.

## Build e testes

```
cargo build --workspace
cargo test --workspace
cargo test --release --workspace -- --ignored   # testes pesados
```

Benchmark sintético:

```
cargo run --release -p malix-orchestrator --bin malix-bench -- 20000 uno
cargo run --release -p malix-orchestrator --bin malix-bench -- 20000 espalhado
```

Os números de `docs/BENCHMARKS.md` são do host de desenvolvimento, não de um dispositivo Android.

## Licença

Distribuído sob a GNU General Public License versão 2 (`GPL-2.0-only`). Veja `LICENSE`.
