//! Núcleo GPU (camada RSX). Esqueleto com fila de comandos e framebuffer em software.
//!
//! Os comandos aqui são um protocolo interno do MALIX, não a tabela de métodos do RSX.
//! O mapeamento para os métodos reais do RSX fica como trabalho futuro, e o backend de
//! renderização (Vulkan, por exemplo) substituirá a rasterização em software.
//!
//! Cada buffer guarda se está uniforme (toda a área com uma só cor). Um `Clear` com a
//! mesma cor de um buffer já uniforme é ignorado. Qualquer futura operação de desenho
//! deve invalidar esse estado.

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
}

struct Buffer {
    pixels: Vec<u32>,
    /// `Some(cor)` quando todos os pixels já têm essa cor.
    uniform: Option<u32>,
}

impl Buffer {
    fn new(len: usize, color: u32) -> Self {
        Self { pixels: vec![color; len], uniform: Some(color) }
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
                Command::Clear => {
                    if self.back.uniform != Some(self.clear_color) {
                        self.back.pixels.fill(self.clear_color);
                        self.back.uniform = Some(self.clear_color);
                        self.fills += 1;
                    }
                }
                Command::Present => {
                    std::mem::swap(&mut self.front, &mut self.back);
                    self.presented += 1;
                }
            }
            n += 1;
        }
        n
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

    /// Quantas vezes um `Clear` precisou preencher o buffer de fato.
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
