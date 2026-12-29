# Linha de base do benchmark

Medições do `malix-bench` (build release), 20.000 rodadas, 5 execuções por modo, mediana.

Comando:

```
cargo run --release -p malix-orchestrator --bin malix-bench -- 20000 uno
cargo run --release -p malix-orchestrator --bin malix-bench -- 20000 espalhado
```

| Modo | Tempo total | GPU por rodada | Pixels escritos | Quadros |
|---|---|---|---|---|
| `uno` (um retângulo 640×360 + Clear por quadro) | 71,1 ms | 3.372 ns | 615.859.200 | 1.333 |
| `espalhado` (dez retângulos 2×2 + Clear por quadro) | 6,3 ms | 146 ns | 5.211.944 | 266 |

Observações:

- Os números são do host de desenvolvimento, não de um celular ARM64. Compare só execuções na mesma máquina.
- A variação entre execuções fica em torno de 10–20%. Por isso a mediana, não um valor único.
- O modo `espalhado` ficou com menos quadros que o `uno` porque cada quadro tem mais comandos, e o laço da PPU é mais longo. Compare os pixels escritos e o ns por rodada, não a contagem de quadros.
