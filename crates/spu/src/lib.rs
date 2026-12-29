//! Núcleo SPU (Synergistic Processing Unit) do Cell. Interpretador mínimo:
//! 128 registradores de 128 bits, memória local de 256 KiB e um subconjunto de instruções.
//! Operações escalares usam o slot preferencial (palavra 0), como no hardware.

pub const LOCAL_STORE_SIZE: usize = 256 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepError {
    IllegalInstruction { pc: u32, word: u32 },
}

pub struct Spu {
    /// Registradores de 128 bits, representados como 4 palavras de 32 bits (lane 0 = mais significativa).
    pub regs: [[u32; 4]; 128],
    /// Memória local (LS), endereçada em bytes, big-endian.
    pub ls: Vec<u8>,
    pub pc: u32,
}

impl Spu {
    pub fn new(entry: u32) -> Self {
        Self { regs: [[0; 4]; 128], ls: vec![0; LOCAL_STORE_SIZE], pc: entry }
    }

    /// Endereço de quadword: alinhado a 16 bytes e dentro da LS (o hardware ignora os bits altos).
    fn quad_addr(addr: u32) -> usize {
        (addr as usize) & (LOCAL_STORE_SIZE - 1) & !0xf
    }

    fn load_quad(&self, addr: u32) -> [u32; 4] {
        let a = Self::quad_addr(addr);
        let mut out = [0u32; 4];
        for (i, lane) in out.iter_mut().enumerate() {
            let o = a + 4 * i;
            *lane = u32::from_be_bytes(self.ls[o..o + 4].try_into().unwrap());
        }
        out
    }

    fn store_quad(&mut self, addr: u32, value: [u32; 4]) {
        let a = Self::quad_addr(addr);
        for (i, lane) in value.iter().enumerate() {
            let o = a + 4 * i;
            self.ls[o..o + 4].copy_from_slice(&lane.to_be_bytes());
        }
    }

    /// Executa uma instrução no PC atual. O PC é em bytes e alinhado a 4.
    pub fn step(&mut self) -> Result<(), StepError> {
        let a = self.pc as usize & (LOCAL_STORE_SIZE - 1);
        let word = u32::from_be_bytes(self.ls[a..a + 4].try_into().unwrap());
        let illegal = StepError::IllegalInstruction { pc: self.pc, word };

        let op11 = word >> 21; // formato RR
        let op9 = word >> 23; // formato RI16
        let op8 = word >> 24; // formato RI10
        let rt = (word & 0x7f) as usize;
        let ra = ((word >> 7) & 0x7f) as usize;
        let rb = ((word >> 14) & 0x7f) as usize;
        let i16v = ((word >> 7) & 0xffff) as u16 as i16 as i32;
        // Extensão de sinal de 10 bits.
        let i10 = ((((word >> 14) & 0x3ff) as i32) << 22) >> 22;

        if op9 == 0x81 {
            // il rT, I16: carrega imediato (com sinal) em todas as palavras
            let v = i16v as u32;
            self.regs[rt] = [v; 4];
        } else if op11 == 0x0c0 {
            // a rT, rA, rB: soma de palavras, lane a lane
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = [
                x[0].wrapping_add(y[0]),
                x[1].wrapping_add(y[1]),
                x[2].wrapping_add(y[2]),
                x[3].wrapping_add(y[3]),
            ];
        } else if op11 == 0x201 {
            // nop
        } else if op8 == 0x1c {
            // ai rT, rA, I10: soma imediata
            let x = self.regs[ra];
            let v = i10 as u32;
            self.regs[rt] = [
                x[0].wrapping_add(v),
                x[1].wrapping_add(v),
                x[2].wrapping_add(v),
                x[3].wrapping_add(v),
            ];
        } else if op8 == 0x34 {
            // lqd rT, I10(rA): carrega quadword; deslocamento escalado por 16
            let ea = self.regs[ra][0].wrapping_add((i10 << 4) as u32);
            self.regs[rt] = self.load_quad(ea);
        } else if op8 == 0x24 {
            // stqd rT, I10(rA): armazena quadword
            let ea = self.regs[ra][0].wrapping_add((i10 << 4) as u32);
            self.store_quad(ea, self.regs[rt]);
        } else {
            return Err(illegal);
        }
        self.pc = self.pc.wrapping_add(4);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put(spu: &mut Spu, at: u32, words: &[u32]) {
        for (i, w) in words.iter().enumerate() {
            let o = at as usize + 4 * i;
            spu.ls[o..o + 4].copy_from_slice(&w.to_be_bytes());
        }
    }

    fn il(rt: u32, imm: i16) -> u32 {
        (0x81 << 23) | ((imm as u16 as u32) << 7) | rt
    }
    fn ai(rt: u32, ra: u32, imm: i16) -> u32 {
        (0x1c << 24) | (((imm as u16 as u32) & 0x3ff) << 14) | (ra << 7) | rt
    }
    fn a(rt: u32, ra: u32, rb: u32) -> u32 {
        (0x0c0 << 21) | (rb << 14) | (ra << 7) | rt
    }

    #[test]
    fn il_preenche_todas_as_palavras() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[il(5, -2)]);
        spu.step().unwrap();
        assert_eq!(spu.regs[5], [0xffff_fffe; 4]);
    }

    #[test]
    fn ai_e_a_somam_lane_a_lane() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[il(1, 10), ai(2, 1, 5), a(3, 1, 2)]);
        for _ in 0..3 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[2], [15; 4]);
        assert_eq!(spu.regs[3], [25; 4]);
    }

    #[test]
    fn stqd_e_lqd_fazem_ida_e_volta() {
        let mut spu = Spu::new(0);
        // il r1, 0x100 ; il r2, 7 ; stqd r2, 0(r1) ; lqd r4, 0(r1)
        let stqd = (0x24 << 24) | (0 << 14) | (1 << 7) | 2;
        let lqd = (0x34 << 24) | (0 << 14) | (1 << 7) | 4;
        put(&mut spu, 0, &[il(1, 0x100), il(2, 7), stqd, lqd]);
        for _ in 0..4 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[4], [7; 4]);
    }

    #[test]
    fn instrucao_desconhecida_retorna_erro() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[0xffff_ffff]);
        assert!(matches!(spu.step(), Err(StepError::IllegalInstruction { pc: 0, .. })));
    }
}
