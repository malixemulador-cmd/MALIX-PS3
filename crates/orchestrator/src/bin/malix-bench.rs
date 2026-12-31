//! Benchmark sintético do agendador. Roda um laço da PPU que envia Clear e Present à GPU
//! e imprime os contadores do `Machine`.
//!
//! Uso: `cargo run --release -p malix-orchestrator --bin malix-bench -- [rodadas] [modo]`
//! Modos: `uno` (um retângulo 640x360 por quadro, padrão) e `espalhado` (dez retângulos
//! 2x2 em posições distantes por quadro). Padrão: 20000 rodadas. Os tempos são de parede do
//! host, não ciclos do Cell.

use std::time::Instant;

use malix_gpu::Gpu;
use malix_orchestrator::machine::{Machine, GPU_FIFO_ADDR};
use malix_ppu::Memory;

const FIFO_CLEAR: i16 = 2;
const FIFO_PRESENT: i16 = 3;
const FIFO_FILL_RECT: i16 = 4;

fn addi(rd: u32, ra: u32, simm: i16) -> u32 {
    (14 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
}
fn addis(rd: u32, ra: u32, simm: i16) -> u32 {
    (15 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
}
fn stw(rs: u32, ra: u32, d: i16) -> u32 {
    (36 << 26) | (rs << 21) | (ra << 16) | (d as u16 as u32)
}
/// b com deslocamento relativo em bytes (25 bits de LI, múltiplo de 4).
fn b(offset: i32) -> u32 {
    (18 << 26) | ((offset as u32) & 0x03ff_fffc)
}

/// Programa "uno": Clear, um retângulo 640x360 na origem, Present; volta ao início.
fn programa_uno() -> Vec<u32> {
    // r3 = janela da GPU; r4 = código; r5..r7 = argumentos.
    vec![
        addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16),
        addi(4, 0, FIFO_CLEAR),
        stw(4, 3, 0),
        addi(4, 0, FIFO_FILL_RECT),
        stw(4, 3, 0),
        addi(5, 0, 0), // posição (0, 0)
        stw(5, 3, 0),
        addis(6, 0, 640), // 640 << 16
        addi(6, 6, 360), // | 360
        stw(6, 3, 0),
        addi(7, 0, 0x7fff), // cor
        stw(7, 3, 0),
        addi(4, 0, FIFO_PRESENT),
        stw(4, 3, 0),
        b(-56),
    ]
}

/// Programa "espalhado": Clear, dez retângulos 2x2 em posições distantes, Present.
fn programa_espalhado() -> Vec<u32> {
    let mut p = vec![
        addis(3, 0, (GPU_FIFO_ADDR >> 16) as i16), // r3 = janela da GPU
        addis(6, 0, 2),                            // r6 = tamanho 2 x 2
        addi(6, 6, 2),
        addi(7, 0, 0x7fff), // r7 = cor
        addi(4, 0, FIFO_CLEAR),
        stw(4, 3, 0),
    ];
    // Índice de palavra do Clear do laço: o salto volta a ele a cada quadro.
    let clear_inicio = 4i32;
    for i in 0..10i16 {
        let x = 100 + i * 100;
        let y = 50 + i * 60;
        p.push(addi(4, 0, FIFO_FILL_RECT));
        p.push(stw(4, 3, 0));
        p.push(addis(5, 0, 0));
        p.push(addi(5, 5, 0));
        // posição empacotada: (x << 16 | y), montada em duas instruções
        let pos = ((x as u32) << 16) | y as u32;
        let last = p.len() - 2;
        p[last] = addis(5, 0, (pos >> 16) as i16);
        p[last + 1] = addi(5, 5, (pos & 0xffff) as i16);
        p.push(stw(5, 3, 0));
        p.push(stw(6, 3, 0));
        p.push(stw(7, 3, 0));
    }
    p.push(addi(4, 0, FIFO_PRESENT));
    p.push(stw(4, 3, 0));
    // O salto volta ao Clear: destino em bytes menos o endereço do próprio b.
    let voltar = clear_inicio * 4 - (p.len() as i32) * 4;
    p.push(b(voltar));
    p
}

/// Contadores determinísticos de uma execução. Não dependem do tempo, por isso servem de
/// teste de regressão: o `malix-bench` imprime os tempos, e os testes travam estes números.
#[derive(Debug, PartialEq, Eq)]
struct Contagens {
    rodadas: u64,
    pixels: u64,
    quadros: u64,
    comandos_gpu: u64,
}

/// Carrega o programa no endereço 0 e roda `rounds` rodadas.
fn executar(program: &[u32], rounds: u64) -> Result<(Contagens, Machine), String> {
    let mut m = Machine::new(0, 8192, Gpu::default());
    for (i, w) in program.iter().enumerate() {
        m.ppu_mem.write_u32(4 * i as u64, *w);
    }
    m.run(rounds as usize).map_err(|e| format!("erro na rodada: {e:?}"))?;
    let c = Contagens {
        rodadas: m.stats().rounds,
        pixels: m.gpu.pixels_written(),
        quadros: m.gpu.presented_frames(),
        comandos_gpu: m.stats().gpu_commands,
    };
    Ok((c, m))
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let rounds: u64 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(20_000);
    let modo = args.get(2).map(String::as_str).unwrap_or("uno");
    let program = match modo {
        "uno" => programa_uno(),
        "espalhado" => programa_espalhado(),
        outro => {
            eprintln!("modo desconhecido: {outro} (use uno ou espalhado)");
            std::process::exit(2);
        }
    };

    let start = Instant::now();
    let (_, m) = match executar(&program, rounds) {
        Ok(r) => r,
        Err(e) => {
            eprintln!("{e}");
            std::process::exit(1);
        }
    };
    let wall = start.elapsed();

    let s = m.stats();
    let per = |n: u64| n as f64 / s.rounds.max(1) as f64;
    println!("modo               {modo}");
    println!("rodadas            {}", s.rounds);
    println!("tempo de parede    {:.3} ms", wall.as_secs_f64() * 1e3);
    println!("ppu passos         {} ({:.1} ns/rodada)", s.ppu_steps, per(s.ppu_nanos));
    println!("spu passos         {} travamentos {} ({:.1} ns/rodada)", s.spu_steps, s.spu_stalls, per(s.spu_nanos));
    println!("gpu comandos       {} ({:.1} ns/rodada)", s.gpu_commands, per(s.gpu_nanos));
    println!("pixels escritos    {}", m.gpu.pixels_written());
    println!("quadros            {}", m.gpu.presented_frames());
}

#[cfg(test)]
mod testes_de_regressao {
    use super::*;

    // Valores de 2000 rodadas, travados pelo código atual. Se mudarem de propósito
    // (comportamento novo da GPU ou do escalonador), atualize aqui e em docs/BENCHMARKS.md.

    #[test]
    fn modo_uno_contagens_estaveis() {
        let (c, _) = executar(&programa_uno(), 2000).unwrap();
        assert_eq!(
            c,
            Contagens { rodadas: 2000, pixels: 62_899_200, quadros: 133, comandos_gpu: 400 }
        );
    }

    #[test]
    fn modo_espalhado_contagens_estaveis() {
        let (c, _) = executar(&programa_espalhado(), 2000).unwrap();
        assert_eq!(
            c,
            Contagens { rodadas: 2000, pixels: 2_161_064, quadros: 26, comandos_gpu: 319 }
        );
    }

    #[test]
    fn execucao_e_deterministica() {
        let a = executar(&programa_espalhado(), 500).unwrap().0;
        let b = executar(&programa_espalhado(), 500).unwrap().0;
        assert_eq!(a, b);
    }
}
