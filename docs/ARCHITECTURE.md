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

## Orquestrador (implementado)
- `state.rs`: máquina de estados do ciclo de vida (Idle → Loading → Running ⇄ Paused → Stopped), com transições inválidas rejeitadas.
- `bus.rs`: canais `std::sync::mpsc` por núcleo (comando para o núcleo, sinal de volta ao orquestrador). Sem dependências externas por enquanto.
- `lib.rs`: `Orchestrator::dispatch` aplica o evento ao estado global e propaga `Start`, `Pause`, `Resume` e `Shutdown` aos núcleos registrados.

Motivo para Rust no orquestrador: segurança de memória e concorrência no código que coordena threads, sem custo de runtime, deixando o núcleo de CPU/GPU, mais crítico para desempenho, livre para usar código de baixo nível onde for necessário.

## Próximos passos
- Trocar os canais por uma fila sem bloqueio quando houver medição de latência real.
- Afinidade de threads por núcleo, separada por plataforma Android.
