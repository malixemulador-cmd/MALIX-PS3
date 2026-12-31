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

## Ajustes do app

A aba **Ajustes** guarda preferências reais em `SharedPreferences` (`Ajustes.kt`):

- **Controles**: mapa de teclas, inversão dos analógicos, zona morta e desenho grande do controle (`PadDiagram.kt`).
- **Gráficos e vídeo**: resolução do quadro (480×272 a 1920×1080), suavização bilinear, escala e contador de quadros.
- **Áudio**: volume, mudo, canais e buffer — guardados para quando o núcleo tiver saída de som.
- **Desempenho**: perfis de velocidade (Econômico, Equilibrado, Rápido, Extremo), otimização extrema, lote de rodadas, pausa entre lotes e memória da máquina.

Resolução, memória, perfil e exibição são lidos pela `PlayActivity` ao abrir o jogo. O núcleo em Rust, a ponte JNI e a lógica de emulação não mudam.

## Licença

Distribuído sob a GNU General Public License versão 2 (`GPL-2.0-only`). Veja `LICENSE`.
