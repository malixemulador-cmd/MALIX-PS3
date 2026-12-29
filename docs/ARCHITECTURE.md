# Arquitetura MALIX-PS3 (rascunho)

## Crates
- `orchestrator`: binário/biblioteca em Rust. Ciclo de vida do jogo, agendamento de threads, configuração, comunicação entre núcleos.
- `ppu`: núcleo PowerPC (PPU do Cell).
- `spu`: núcleos SPU do Cell.
- `gpu`: camada RSX/Vulkan.
- `android-bridge`: JNI/NDK e integração com a UI Android.

## Pendências
- Licença: GPLv2, com reuso permitido de trechos do RPCS3 (o projeto inteiro segue GPLv2 e o código-fonte é distribuído).
- Escolha do backend de JIT.
- Perfil de alvo ARM64 de referência.
