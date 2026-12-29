//! Núcleo GPU (camada RSX). Esqueleto com fila de comandos e framebuffer em software.
//!
//! Os comandos aqui são um protocolo interno do MALIX, não a tabela de métodos do RSX.
//! O mapeamento para os métodos reais do RSX fica como trabalho futuro, e o backend de
//! renderização (Vulkan, por exemplo) substituirá a rasterização em software.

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
    /// Apresenta o framebuffer de trabalho na tela.
    Present,
}

pub struct Gpu {
    width: usize,
    height: usize,
    clear_color: u32,
    /// Framebuffer de trabalho, ARGB 0xAARRGGBB, linha a linha.
    back: Vec<u32>,
    /// Último quadro apresentado.
    front: Vec<u32>,
    fifo: VecDeque<Command>,
    presented: u64,
}

impl Gpu {
    pub fn new(width: usize, height: usize) -> Self {
        Self {
            width,
            height,
            clear_color: 0xff00_0000,
            back: vec![0; width * height],
            front: vec![0; width * height],
            fifo: VecDeque::new(),
            presented: 0,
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
                Command::Clear => self.back.fill(self.clear_color),
                Command::Present => {
                    // Troca de buffers: sem copiar o quadro. O novo alvo de desenho é o
                    // buffer antigo da tela, que pode conter dados de quadros anteriores.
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
        &self.front
    }

    pub fn pixel(&self, x: usize, y: usize) -> Option<u32> {
        if x < self.width && y < self.height {
            Some(self.front[y * self.width + x])
        } else {
            None
        }
    }

    pub fn presented_frames(&self) -> u64 {
        self.presented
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
