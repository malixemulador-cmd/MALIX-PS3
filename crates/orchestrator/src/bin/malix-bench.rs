//! Benchmark sintético do agendador. Roda um laço da PPU que envia Clear e Present à GPU
//! e imprime os contadores do `Machine`.
//!
//! Uso: `cargo run --release -p malix-orchestrator --bin malix-bench -- [rodadas]`
//! (padrão: 20000 rodadas). Os tempos são de parede do host, não ciclos do Cell.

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

fn main() {
    let rounds: u64 = std::env::args()
        .nth(1)
        .and_then(|s| s.parse().ok())
        .unwrap_or(20_000);

    // Laço: Clear, um retângulo de 640x360 na origem, Present; volta ao início.
    // r3 = janela da GPU; r4 = código; r5..r7 = argumentos.
    let program = [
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
    ];

    let mut m = Machine::new(0, 4096, Gpu::default());
    for (i, w) in program.iter().enumerate() {
        m.ppu_mem.write_u32(4 * i as u64, *w);
    }

    let start = Instant::now();
    if let Err(e) = m.run(rounds as usize) {
        eprintln!("erro na rodada: {e:?}");
        std::process::exit(1);
    }
    let wall = start.elapsed();

    let s = m.stats();
    let per = |n: u64| n as f64 / s.rounds.max(1) as f64;
    println!("rodadas            {}", s.rounds);
    println!("tempo de parede    {:.3} ms", wall.as_secs_f64() * 1e3);
    println!("ppu passos         {} ({:.1} ns/rodada)", s.ppu_steps, per(s.ppu_nanos));
    println!("spu passos         {} travamentos {} ({:.1} ns/rodada)", s.spu_steps, s.spu_stalls, per(s.spu_nanos));
    println!("gpu comandos       {} ({:.1} ns/rodada)", s.gpu_commands, per(s.gpu_nanos));
    println!("quadros            {}", m.gpu.presented_frames());
}
