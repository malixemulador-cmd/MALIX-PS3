# Arquitetura MALIX-PS3

## Crates
- `orchestrator`: ciclo de vida do jogo, barramento entre núcleos, escalonador, memória da PPU, binário `malix-orchestrator` e benchmark `malix-bench`.
- `ppu`: interpretador PowerPC 64 (PPU do Cell), big-endian.
- `spu`: interpretador SPU (128 registradores de 128 bits, memória local de 256 KiB, mailboxes por canal).
- `gpu`: rasterizador de software com a FIFO de comandos (sem RSX real ainda).
- `loader`: carregador ELF64 PowerPC. SELF ainda não é suportado.
- `lv2`: chamadas de sistema mínimas.
- `android-bridge`: API C (`malix_*`) usada pelo app Android via JNI.
- `android/`: app Kotlin (biblioteca, tela de jogo, depuração, controle).

## Escalonador (`machine.rs`)
Cada rodada, em ordem: portas dos núcleos (`SpuPort`, `GpuPort`) trocam mensagens, a PPU executa uma instrução, as chamadas LV2 pendentes são resolvidas, a SPU executa uma instrução e a GPU processa a FIFO.
`Machine::run(n)` para antes se o LV2 registrar saída do processo.
Estatísticas por núcleo (contagem e nanossegundos) ficam em `Stats`.

## Comunicação PPU → GPU
A PPU escreve palavras de 32 bits numa janela fora da RAM (`GPU_FIFO_ADDR = 0x7000_0000`). O decodificador monta comandos com os argumentos de cada um:
- `1 + cor`: SetClearColor
- `2`: Clear
- `3`: Present (troca os buffers)
- `4 + (x<<16|y)`, `(w<<16|h)`, `cor`: FillRect

Palavra desconhecida gera erro `GpuFifo`. Este protocolo é interno ao MALIX, não é o formato do RSX.

## GPU: buffers e retângulos sujos
- Dois buffers: `Present` troca o da frente com o de trás.
- Cada buffer tem uma cor de fundo e até `MAX_DIRTY = 8` retângulos sujos. Ao passar do limite, o par de retângulos de menor custo é fundido (`merge_closest`, com custo com sinal para não estourar em sobreposição).
- `Clear` não faz nada se o buffer já tem a cor pedida.
- Contadores `pixels_written` e `fills` alimentam o benchmark.

Os testes comparam a GPU com um modelo de referência ingênuo, com entradas aleatórias e casos de borda.

## LV2 (`lv2`)
| Chamada | Número | Situação |
|---|---|---|
| `SYS_PROCESS_GETPID` | 1 | a confirmar |
| `SYS_PROCESS_EXIT` | 22 | a confirmar |
| `SYS_TTY_WRITE` | 403 | a confirmar; grava a quantidade escrita em `args[3]` |

Ponteiros do programa são validados contra o tamanho da memória. Ponteiro inválido devolve `EFAULT`, nunca derruba o emulador.

## Controle
- A PPU lê o estado do controle em `PAD_ADDR = 0x7100_0000`: uma palavra de botões e uma de analógicos (`lx<<24 | ly<<16 | rx<<8 | ry`).
- Os bits dos botões estão em `machine::pad` (Rust) e em `PadInput.kt` (Kotlin). Um teste lê o Kotlin e garante que os dois lados batem.
- A ordem dos bits é convenção interna, ainda não confirmada com um controle real.

## Android
- `android-bridge` compila como `cdylib` com `extern "C"`. Funções: `malix_machine_new/free/load_elf/run/stats/frame/set_pad`. Códigos de erro têm valores fixos (0 OK, -1 ponteiro nulo, -2 carga, -3 PPU, -4 SPU, -5 FIFO da GPU, -6 pânico, -7 buffer pequeno, -8 falha de memória).
- `jni_bridge.c` expõe as funções ao Kotlin (`MalixNative`).
- Bibliotecas nativas: arm64-v8a (núcleo completo) e armeabi-v7a (o mesmo núcleo compilado para 32 bits, para instalar e testar telas em celulares antigos).
- `MalixNative.disponivel` é `false` quando a biblioteca não carrega; as telas continuam abertas e avisam que o núcleo não está disponível.
- Telas: `LibraryActivity` (biblioteca em tela cheia com menu lateral), `PlayActivity` (laço de execução e renderização a ~30 fps), `MainActivity` (depuração: escolhe ELF, roda rodadas e mostra estatísticas).

## Pendências
- Licença: GPLv2, com reuso permitido de trechos do RPCS3 (o projeto inteiro segue GPLv2 e o código-fonte é distribuído).
- Cobertura de instruções: PPU ainda sem ponto flutuante, vetorial e variantes com carry; SPU sem canais além de mailbox e instruções de comparação.
- LV2: threads, memória, temporizadores, sistema de arquivos e sincronização.
- SELF: decriptação depende de chaves e de decisão jurídica.
- GPU: mapeamento real do RSX e backend de GPU.
- Escolha do backend de JIT.
- Validar os códigos de operação e os números LV2 marcados como "a confirmar" contra a documentação.

## Motivo para Rust no orquestrador
Segurança de memória e concorrência no código que coordena threads, sem custo de runtime. O núcleo de CPU e GPU, mais crítico para desempenho, fica livre para usar código de baixo nível onde for necessário.
