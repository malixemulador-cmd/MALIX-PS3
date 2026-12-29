//! Núcleo GPU (camada RSX). Esqueleto com fila de comandos e framebuffer em software.
//!
//! Os comandos aqui são um protocolo interno do MALIX, não a tabela de métodos do RSX.
//! O mapeamento para os métodos reais do RSX fica como trabalho futuro, e o backend de
//! renderização (Vulkan, por exemplo) substituirá a rasterização em software.
//!
//! Cada buffer guarda uma cor de fundo `bg` e uma lista de retângulos sujos `dirty`.
//! Invariante: todo pixel fora de `dirty` tem a cor `bg`. Um `Clear` com a cor `bg` só
//! preenche os retângulos sujos. Quando a lista passa de `MAX_DIRTY` entradas, o par mais
//! barato de fundir é unido, para limitar o custo de manter a lista.

use std::collections::VecDeque;

pub const DEFAULT_WIDTH: usize = 1280;
pub const DEFAULT_HEIGHT: usize = 720;
/// Máximo de retângulos sujos guardados por buffer antes de virar um só.
pub const MAX_DIRTY: usize = 8;

/// Comandos internos da GPU.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Command {
    /// Define a cor de limpeza no formato 0xAARRGGBB.
    SetClearColor(u32),
    /// Limpa o framebuffer de trabalho com a cor de limpeza.
    Clear,
    /// Apresenta o framebuffer de trabalho na tela (troca de buffers).
    Present,
    /// Preenche um retângulo do buffer de desenho com uma cor 0xAARRGGBB.
    /// A área é recortada aos limites do quadro.
    FillRect { x: u32, y: u32, w: u32, h: u32, color: u32 },
}

/// Retângulo meio-aberto: [x0, x1) × [y0, y1).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Rect {
    x0: usize,
    y0: usize,
    x1: usize,
    y1: usize,
}

impl Rect {
    fn union(self, other: Rect) -> Rect {
        Rect {
            x0: self.x0.min(other.x0),
            y0: self.y0.min(other.y0),
            x1: self.x1.max(other.x1),
            y1: self.y1.max(other.y1),
        }
    }
}

fn area(r: Rect) -> usize {
    (r.x1 - r.x0) * (r.y1 - r.y0)
}

/// Funde o par de retângulos cuja união cresce menos em área. Reduz a lista em um.
/// Assim, desenhos espalhados não viram um retângulo gigante, como aconteceria com uma
/// caixa única.
fn merge_closest(rects: &mut Vec<Rect>) {
    // O custo pode ser negativo quando os retângulos se sobrepõem (a união tem menos área
    // que a soma), por isso é calculado com sinal.
    let mut best = (0usize, 1usize, i64::MAX);
    for i in 0..rects.len() {
        for j in (i + 1)..rects.len() {
            let u = rects[i].union(rects[j]);
            let cost = area(u) as i64 - area(rects[i]) as i64 - area(rects[j]) as i64;
            if cost < best.2 {
                best = (i, j, cost);
            }
        }
    }
    let (i, j, _) = best;
    let merged = rects[i].union(rects[j]);
    rects.swap_remove(j);
    rects[i] = merged;
}

struct Buffer {
    pixels: Vec<u32>,
    /// Cor de todos os pixels fora de `dirty`.
    bg: u32,
    /// Retângulos que podem diferir de `bg`. Vazio quando o buffer é uniforme em `bg`.
    dirty: Vec<Rect>,
}

impl Buffer {
    fn new(len: usize, color: u32) -> Self {
        Self { pixels: vec![color; len], bg: color, dirty: Vec::new() }
    }
}

pub struct Gpu {
    width: usize,
    height: usize,
    clear_color: u32,
    /// Buffer de desenho.
    back: Buffer,
    /// Buffer exibido na tela.
    front: Buffer,
    fifo: VecDeque<Command>,
    presented: u64,
    fills: u64,
    written: u64,
}

impl Gpu {
    pub fn new(width: usize, height: usize) -> Self {
        let len = width * height;
        Self {
            width,
            height,
            clear_color: 0xff00_0000,
            back: Buffer::new(len, 0),
            front: Buffer::new(len, 0),
            fifo: VecDeque::new(),
            presented: 0,
            fills: 0,
            written: 0,
        }
    }

    pub fn push(&mut self, cmd: Command) {
        self.fifo.push_back(cmd);
    }

    /// Consome a fila de comandos. Devolve quantos comandos foram executados.
    pub fn process(&mut self) -> usize {
        let mut n = 0;
        while let Some(cmd) = self.fifo.pop_front() {
            match cmd {
                Command::SetClearColor(c) => self.clear_color = c,
                Command::Clear => self.clear_back(),
                Command::Present => {
                    std::mem::swap(&mut self.front, &mut self.back);
                    self.presented += 1;
                }
                Command::FillRect { x, y, w, h, color } => {
                    self.fill_rect(x as usize, y as usize, w as usize, h as usize, color);
                }
            }
            n += 1;
        }
        n
    }

    fn clear_back(&mut self) {
        let c = self.clear_color;
        if self.back.bg == c {
            // Só os retângulos sujos podem diferir do fundo.
            if self.back.dirty.is_empty() {
                return;
            }
            let rects = std::mem::take(&mut self.back.dirty);
            for r in rects {
                self.fill_region(r, c);
            }
        } else {
            // Fundo diferente: preenche o quadro inteiro.
            self.back.pixels.fill(c);
            self.written += self.back.pixels.len() as u64;
            self.back.bg = c;
            self.back.dirty.clear();
        }
        self.fills += 1;
    }

    fn fill_region(&mut self, r: Rect, color: u32) {
        let w = r.x1 - r.x0;
        for row in r.y0..r.y1 {
            let start = row * self.width + r.x0;
            self.back.pixels[start..start + w].fill(color);
        }
        self.written += ((r.y1 - r.y0) * w) as u64;
    }

    fn fill_rect(&mut self, x: usize, y: usize, w: usize, h: usize, color: u32) {
        let x1 = (x + w).min(self.width);
        let y1 = (y + h).min(self.height);
        if x >= self.width || y >= self.height || x1 <= x || y1 <= y {
            return;
        }
        let r = Rect { x0: x, y0: y, x1, y1 };
        if x == 0 && y == 0 && x1 == self.width && y1 == self.height {
            self.back.pixels.fill(color);
            self.written += self.back.pixels.len() as u64;
            self.back.bg = color;
            self.back.dirty.clear();
            return;
        }
        self.fill_region(r, color);
        self.back.dirty.push(r);
        if self.back.dirty.len() > MAX_DIRTY {
            merge_closest(&mut self.back.dirty);
        }
    }

    /// Dimensões do quadro, em pixels: (largura, altura).
    pub fn size(&self) -> (usize, usize) {
        (self.width, self.height)
    }

    /// Último quadro apresentado.
    pub fn front(&self) -> &[u32] {
        &self.front.pixels
    }

    pub fn pixel(&self, x: usize, y: usize) -> Option<u32> {
        if x < self.width && y < self.height {
            Some(self.front.pixels[y * self.width + x])
        } else {
            None
        }
    }

    pub fn presented_frames(&self) -> u64 {
        self.presented
    }

    /// Quantas vezes um `Clear` precisou preencher pixels de fato.
    pub fn fills(&self) -> u64 {
        self.fills
    }

    /// Total de pixels escritos por limpezas e desenhos, para medir o trabalho real.
    pub fn pixels_written(&self) -> u64 {
        self.written
    }

    pub fn pending(&self) -> usize {
        self.fifo.len()
    }
}

impl Default for Gpu {
    fn default() -> Self {
        Self::new(DEFAULT_WIDTH, DEFAULT_HEIGHT)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clear_e_present_mostram_a_cor() {
        let mut gpu = Gpu::new(4, 2);
        gpu.push(Command::SetClearColor(0xff11_2233));
        gpu.push(Command::Clear);
        gpu.push(Command::Present);
        assert_eq!(gpu.process(), 3);
        assert_eq!(gpu.pixel(0, 0), Some(0xff11_2233));
        assert_eq!(gpu.pixel(3, 1), Some(0xff11_2233));
        assert_eq!(gpu.presented_frames(), 1);
    }

    #[test]
    fn present_sem_clear_mostra_o_buffer_nao_limpo() {
        let mut gpu = Gpu::new(2, 2);
        gpu.push(Command::SetClearColor(0xffff_ffff));
        gpu.push(Command::Clear);
        gpu.push(Command::Present);
        gpu.process();
        // Sem Clear, o Present troca buffers: a tela passa a mostrar o buffer que nunca
        // foi limpado (zeros), como em um double buffering real.
        gpu.push(Command::SetClearColor(0xff00_0000));
        gpu.push(Command::Present);
        gpu.process();
        assert_eq!(gpu.pixel(0, 0), Some(0));
        assert_eq!(gpu.presented_frames(), 2);
    }

    #[test]
    fn clear_com_buffer_ja_uniforme_nao_preenche_de_novo() {
        let mut gpu = Gpu::new(4, 2);
        gpu.push(Command::SetClearColor(0xff00_00aa));
        gpu.push(Command::Clear); // back era 0: preenche
        gpu.push(Command::Present); // troca: front = c, back = 0 uniforme
        gpu.push(Command::Clear); // back = 0 != c: preenche
        gpu.push(Command::Present); // troca: front = 0, back = c uniforme
        gpu.push(Command::Clear); // back = c já uniforme: ignorado
        gpu.process();
        assert_eq!(gpu.fills(), 2);
        assert_eq!(gpu.presented_frames(), 2);
    }

    #[test]
    fn clear_so_limpa_regiao_suja_quando_fundo_coincide() {
        let mut gpu = Gpu::new(4, 2);
        gpu.push(Command::SetClearColor(0xff00_00aa));
        gpu.push(Command::Clear); // preenche o buffer A inteiro
        gpu.push(Command::FillRect { x: 0, y: 0, w: 1, h: 1, color: 0xff00_ff00 });
        gpu.push(Command::Present); // A (sujo em 1 pixel) vai para a tela
        gpu.push(Command::Clear); // B tem fundo 0: preenche tudo
        gpu.push(Command::Present); // A volta ao back com fundo c e região suja
        gpu.push(Command::Clear); // fundo c: limpa só a região suja
        gpu.process();
        assert_eq!(gpu.fills(), 3);
        // Após o último Clear, o buffer de desenho está limpo, e o Present mostra isso.
        gpu.push(Command::Present);
        gpu.process();
        assert_eq!(gpu.pixel(0, 0), Some(0xff00_00aa));
    }

    #[test]
    fn retangulos_distantes_nao_forcam_limpeza_da_area_entre_eles() {
        let mut gpu = Gpu::new(16, 16);
        gpu.push(Command::SetClearColor(0xff00_00aa));
        gpu.push(Command::Clear); // fundo c no buffer A
        gpu.push(Command::Present); // A -> tela; B tem fundo 0
        gpu.push(Command::Clear); // B: preenche tudo (256 pixels)
        gpu.push(Command::Present); // B -> tela; A volta com fundo c
        gpu.push(Command::FillRect { x: 0, y: 0, w: 1, h: 1, color: 0xff00_ff00 });
        gpu.push(Command::FillRect { x: 15, y: 15, w: 1, h: 1, color: 0xff00_ff00 });
        gpu.process();
        let before = gpu.pixels_written();
        gpu.push(Command::Clear); // fundo c: só os dois pixels sujos
        gpu.process();
        assert_eq!(gpu.pixels_written() - before, 2);
    }

    #[test]
    fn fill_rect_recorta_aos_limites_e_aparece_apos_present() {
        let mut gpu = Gpu::new(4, 2);
        // Retângulo de x=2 até o fim da linha 0: o recorte deve cortar o excesso.
        gpu.push(Command::FillRect { x: 2, y: 0, w: 10, h: 1, color: 0xff00_ff00 });
        gpu.push(Command::Present);
        gpu.process();
        assert_eq!(gpu.pixel(1, 0), Some(0));
        assert_eq!(gpu.pixel(2, 0), Some(0xff00_ff00));
        assert_eq!(gpu.pixel(3, 0), Some(0xff00_ff00));
        assert_eq!(gpu.pixel(0, 1), Some(0));
    }

    #[test]
    fn fill_rect_inteiro_marca_buffer_uniforme() {
        let mut gpu = Gpu::new(4, 2);
        gpu.push(Command::FillRect { x: 0, y: 0, w: 4, h: 2, color: 0xff00_0001 });
        gpu.push(Command::Present);
        gpu.push(Command::Clear); // cor de limpeza padrão é diferente: preenche
        gpu.process();
        assert_eq!(gpu.pixel(3, 1), Some(0xff00_0001));
    }

    #[test]
    fn lista_suja_excedendo_o_limite_funde_e_mantem_o_limite() {
        let mut gpu = Gpu::new(32, 2);
        // MAX_DIRTY + 1 retângulos: o excesso funde o par mais barato, sem passar do limite.
        for i in 0..=(MAX_DIRTY as u32) {
            gpu.push(Command::FillRect { x: i * 2, y: 0, w: 1, h: 1, color: 0xff00_ff00 });
        }
        gpu.process();
        assert_eq!(gpu.back.dirty.len(), MAX_DIRTY);
    }

    #[test]
    fn fusao_prefere_o_par_mais_proximo() {
        let mut rects = vec![
            Rect { x0: 0, y0: 0, x1: 1, y1: 1 },
            Rect { x0: 100, y0: 0, x1: 101, y1: 1 },
            Rect { x0: 1, y0: 0, x1: 2, y1: 1 },
        ];
        merge_closest(&mut rects);
        assert_eq!(rects.len(), 2);
        // Os dois vizinhos em x=0..2 se fundem; o distante em x=100 fica separado.
        assert!(rects.contains(&Rect { x0: 100, y0: 0, x1: 101, y1: 1 }));
        assert!(rects.contains(&Rect { x0: 0, y0: 0, x1: 2, y1: 1 }));
    }

    /// Modelo de referência simples: preenchimento completo, sem nenhuma otimização.
    struct Reference {
        w: usize,
        h: usize,
        clear: u32,
        back: Vec<u32>,
        front: Vec<u32>,
    }

    impl Reference {
        fn new(w: usize, h: usize) -> Self {
            Self { w, h, clear: 0xff00_0000, back: vec![0; w * h], front: vec![0; w * h] }
        }
        fn apply(&mut self, cmd: Command) {
            match cmd {
                Command::SetClearColor(c) => self.clear = c,
                Command::Clear => self.back.fill(self.clear),
                Command::Present => std::mem::swap(&mut self.front, &mut self.back),
                Command::FillRect { x, y, w, h, color } => {
                    let (x, y, w, h) = (x as usize, y as usize, w as usize, h as usize);
                    for row in y..(y + h).min(self.h) {
                        for col in x..(x + w).min(self.w) {
                            self.back[row * self.w + col] = color;
                        }
                    }
                }
            }
        }
    }

    /// Gerador congruencial linear determinístico, para testes reproduzíveis.
    struct Lcg(u64);
    impl Lcg {
        fn next(&mut self, bound: u64) -> u64 {
            self.0 = self.0.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
            (self.0 >> 33) % bound
        }
    }

    #[test]
    fn invariante_bate_com_modelo_de_referencia() {
        const CORES: [u32; 4] = [0xff00_0000, 0xff11_1111, 0xff22_2222, 0xff33_3333];
        for &(w, h) in &[(13usize, 9usize), (32, 16)] {
            for seed in 1..=4u64 {
                let mut rng = Lcg(seed * 7919 + w as u64);
                let mut gpu = Gpu::new(w, h);
                let mut reference = Reference::new(w, h);
                for step in 0..3000 {
                    let cmd = match rng.next(10) {
                        0 => Command::SetClearColor(CORES[rng.next(4) as usize]),
                        1 | 2 => Command::Clear,
                        3 => Command::Present,
                        _ => Command::FillRect {
                            x: rng.next(w as u64 + 4) as u32,
                            y: rng.next(h as u64 + 4) as u32,
                            w: rng.next(w as u64 + 4) as u32,
                            h: rng.next(h as u64 + 4) as u32,
                            color: CORES[rng.next(4) as usize],
                        },
                    };
                    gpu.push(cmd);
                    gpu.process();
                    reference.apply(cmd);
                    assert_eq!(
                        gpu.back.pixels, reference.back,
                        "buffer de desenho divergiu no passo {step} (seed {seed}, {w}x{h}, {cmd:?})"
                    );
                    assert_eq!(
                        gpu.front.pixels, reference.front,
                        "tela divergiu no passo {step} (seed {seed}, {w}x{h}, {cmd:?})"
                    );
                }
            }
        }
    }

    /// Teste pesado da invariante, com muitos comandos e tamanhos maiores.
    /// Rodar com: `cargo test --release -p malix-gpu -- --ignored`
    #[test]
    #[ignore]
    fn invariante_bate_com_modelo_de_referencia_pesado() {
        const CORES: [u32; 4] = [0xff00_0000, 0xff11_1111, 0xff22_2222, 0xff33_3333];
        for &(w, h) in &[(7usize, 5usize), (64, 32), (128, 72)] {
            for seed in 1..=8u64 {
                let mut rng = Lcg(seed * 104729 + w as u64);
                let mut gpu = Gpu::new(w, h);
                let mut reference = Reference::new(w, h);
                for step in 0..100_000 {
                    let cmd = match rng.next(10) {
                        0 => Command::SetClearColor(CORES[rng.next(4) as usize]),
                        1 | 2 => Command::Clear,
                        3 => Command::Present,
                        _ => Command::FillRect {
                            x: rng.next(w as u64 + 4) as u32,
                            y: rng.next(h as u64 + 4) as u32,
                            w: rng.next(w as u64 + 4) as u32,
                            h: rng.next(h as u64 + 4) as u32,
                            color: CORES[rng.next(4) as usize],
                        },
                    };
                    gpu.push(cmd);
                    gpu.process();
                    reference.apply(cmd);
                    assert_eq!(gpu.back.pixels, reference.back, "passo {step}, seed {seed}");
                    assert_eq!(gpu.front.pixels, reference.front, "passo {step}, seed {seed}");
                }
            }
        }
    }

    #[test]
    fn retangulo_de_tamanho_zero_nao_escreve_nada() {
        let mut gpu = Gpu::new(4, 4);
        gpu.push(Command::FillRect { x: 1, y: 1, w: 0, h: 2, color: 0xff00_ff00 });
        gpu.push(Command::FillRect { x: 1, y: 1, w: 2, h: 0, color: 0xff00_ff00 });
        gpu.process();
        assert_eq!(gpu.pixels_written(), 0);
        assert!(gpu.back.dirty.is_empty());
    }

    #[test]
    fn retangulo_fora_da_tela_nao_escreve_nada() {
        let mut gpu = Gpu::new(4, 4);
        gpu.push(Command::FillRect { x: 4, y: 0, w: 3, h: 3, color: 0xff00_ff00 });
        gpu.push(Command::FillRect { x: 0, y: 4, w: 3, h: 3, color: 0xff00_ff00 });
        gpu.push(Command::FillRect { x: u32::MAX, y: u32::MAX, w: u32::MAX, h: u32::MAX, color: 1 });
        gpu.process();
        assert_eq!(gpu.pixels_written(), 0);
        assert!(gpu.back.dirty.is_empty());
    }

    #[test]
    fn retangulo_que_cruza_a_borda_e_recortado() {
        let mut gpu = Gpu::new(4, 4);
        // Começa dentro e estoura a borda direita e inferior: só 1 pixel (3,3) é escrito.
        gpu.push(Command::FillRect { x: 3, y: 3, w: 100, h: 100, color: 0xff00_ff00 });
        gpu.process();
        assert_eq!(gpu.pixels_written(), 1);
        assert_eq!(gpu.back.dirty, vec![Rect { x0: 3, y0: 3, x1: 4, y1: 4 }]);
    }

    #[test]
    fn retangulos_sobrepostos_sao_limpos_pelo_clear() {
        let mut gpu = Gpu::new(16, 16);
        gpu.push(Command::SetClearColor(0xff00_00aa));
        gpu.push(Command::Clear);
        gpu.push(Command::Present); // A com fundo c; B (fundo 0) vai ao back
        gpu.push(Command::Clear); // B preenchido com c
        gpu.push(Command::Present); // A de volta ao back, fundo c, sem sujeira
        // Muitos retângulos sobrepostos, para forçar fusões.
        for i in 0..(MAX_DIRTY as u32 * 3) {
            gpu.push(Command::FillRect { x: i % 5, y: i % 4, w: 6, h: 6, color: 0xff00_ff00 });
        }
        gpu.push(Command::Clear); // deve desfazer tudo que foi desenhado
        gpu.push(Command::Present);
        gpu.process();
        assert!(gpu.front().iter().all(|&p| p == 0xff00_00aa));
    }

    #[test]
    fn fusao_nunca_deixa_pixels_sujos_fora_da_lista() {
        // Versão determinística e menor do teste de equivalência, focada em desenhos
        // sobrepostos e depois um Clear com a mesma cor de fundo.
        let mut gpu = Gpu::new(20, 20);
        gpu.push(Command::SetClearColor(0xff00_0011));
        gpu.push(Command::Clear);
        gpu.push(Command::Present);
        gpu.push(Command::Clear);
        gpu.push(Command::Present);
        for i in 0..20u32 {
            gpu.push(Command::FillRect { x: i, y: (i * 7) % 20, w: 3, h: 3, color: 0xff00_0099 });
        }
        gpu.push(Command::Clear);
        gpu.push(Command::Present);
        gpu.process();
        assert!(gpu.front().iter().all(|&p| p == 0xff00_0011));
        assert!(gpu.back.dirty.len() <= MAX_DIRTY);
    }

    #[test]
    fn pixel_fora_do_quadro_e_none() {
        let gpu = Gpu::new(2, 2);
        assert_eq!(gpu.pixel(2, 0), None);
        assert_eq!(gpu.pixel(0, 2), None);
    }

    #[test]
    fn fila_vazia_nao_faz_nada() {
        let mut gpu = Gpu::default();
        assert_eq!(gpu.process(), 0);
        assert_eq!(gpu.pending(), 0);
    }
}
