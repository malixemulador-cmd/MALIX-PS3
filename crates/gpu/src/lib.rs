//! Núcleo GPU (camada RSX). Esqueleto com fila de comandos e framebuffer em software.
//!
//! Os comandos aqui são um protocolo interno do MALIX, não a tabela de métodos do RSX.
//! O mapeamento para os métodos reais do RSX fica como trabalho futuro, e o backend de
//! renderização (Vulkan, por exemplo) substituirá a rasterização em software.
//!
//! Cada buffer guarda uma cor de fundo `bg` e uma região suja `dirty`. Invariante: todo
//! pixel fora de `dirty` tem a cor `bg`. Um `Clear` só precisa preencher a região suja
//! quando a cor coincide com `bg`, e um retângulo que cobre o quadro inteiro zera a região
//! suja. Qualquer futura operação de desenho deve atualizar `dirty`.

use std::collections::VecDeque;

pub const DEFAULT_WIDTH: usize = 1280;
pub const DEFAULT_HEIGHT: usize = 720;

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

struct Buffer {
    pixels: Vec<u32>,
    /// Cor de todos os pixels fora de `dirty`.
    bg: u32,
    /// Região que pode diferir de `bg`. `None` quando o buffer é uniforme em `bg`.
    dirty: Option<Rect>,
}

impl Buffer {
    fn new(len: usize, color: u32) -> Self {
        Self { pixels: vec![color; len], bg: color, dirty: None }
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
        match (self.back.bg == c, self.back.dirty) {
            // Já é c em toda a área: nada a fazer.
            (true, None) => {}
            // Fundo igual: basta limpar a região suja.
            (true, Some(r)) => {
                self.fill_region(r, c);
                self.back.dirty = None;
                self.fills += 1;
            }
            // Fundo diferente: é preciso preencher o quadro inteiro.
            (false, _) => {
                self.back.pixels.fill(c);
                self.back.bg = c;
                self.back.dirty = None;
                self.fills += 1;
            }
        }
    }

    fn fill_region(&mut self, r: Rect, color: u32) {
        for row in r.y0..r.y1 {
            let start = row * self.width + r.x0;
            self.back.pixels[start..start + (r.x1 - r.x0)].fill(color);
        }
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
            self.back.bg = color;
            self.back.dirty = None;
            return;
        }
        self.fill_region(r, color);
        self.back.dirty = Some(match self.back.dirty {
            Some(d) => d.union(r),
            None => r,
        });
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
