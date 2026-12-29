//! Núcleo PPU (PowerPC 64, Cell). Interpretador mínimo com um subconjunto de instruções.
//! Os campos de instrução usam a convenção de bits do valor de 32 bits (bit 0 = mais significativo
//! do opcode), por isso a extração é feita com deslocamentos sobre `u32`.

/// Acesso à memória do PS3, abstraído para permitir testes com memória simples.
pub trait Memory {
    fn read_u32(&self, addr: u64) -> u32;
    fn write_u32(&mut self, addr: u64, value: u32);
}

/// Memória plana para testes e para o carregador inicial.
pub struct FlatMemory {
    bytes: Vec<u8>,
}

impl FlatMemory {
    pub fn new(size: usize) -> Self {
        Self { bytes: vec![0; size] }
    }
}

impl Memory for FlatMemory {
    fn read_u32(&self, addr: u64) -> u32 {
        let a = addr as usize;
        u32::from_be_bytes(self.bytes[a..a + 4].try_into().unwrap())
    }
    fn write_u32(&mut self, addr: u64, value: u32) {
        let a = addr as usize;
        self.bytes[a..a + 4].copy_from_slice(&value.to_be_bytes());
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepError {
    IllegalInstruction { pc: u64, word: u32 },
}

pub struct Ppu {
    pub gpr: [u64; 32],
    pub pc: u64,
    pub lr: u64,
    pub ctr: u64,
}

impl Ppu {
    pub fn new(entry: u64) -> Self {
        Self { gpr: [0; 32], pc: entry, lr: 0, ctr: 0 }
    }

    /// Executa uma instrução no PC atual.
    pub fn step(&mut self, mem: &mut impl Memory) -> Result<(), StepError> {
        let word = mem.read_u32(self.pc);
        let opcode = word >> 26;
        let rd = ((word >> 21) & 0x1f) as usize;
        let ra = ((word >> 16) & 0x1f) as usize;
        let rb = ((word >> 11) & 0x1f) as usize;
        let imm = word & 0xffff;
        let simm = (imm as u16 as i16) as i64;

        let mut next = self.pc.wrapping_add(4);
        match opcode {
            // addi rD, rA, SIMM (com rA = 0, o valor é o imediato puro)
            14 => {
                let base = if ra == 0 { 0 } else { self.gpr[ra] };
                self.gpr[rd] = base.wrapping_add(simm as u64);
            }
            // addis rD, rA, SIMM << 16
            15 => {
                let base = if ra == 0 { 0 } else { self.gpr[ra] };
                self.gpr[rd] = base.wrapping_add((simm << 16) as u64);
            }
            // ori rA, rS, UIMM (rd aqui é rS)
            24 => {
                self.gpr[ra] = self.gpr[rd] | imm as u64;
            }
            // Formato X/XO, opcode 31. add rD, rA, rB (XO = 266).
            31 => {
                let xo = (word >> 1) & 0x3ff;
                match xo {
                    266 => self.gpr[rd] = self.gpr[ra].wrapping_add(self.gpr[rb]),
                    _ => {
                        return Err(StepError::IllegalInstruction { pc: self.pc, word });
                    }
                }
            }
            // b / bl: salto incondicional com deslocamento de 26 bits.
            18 => {
                let li = (word & 0x03ff_fffc) as i32;
                let li = (li << 6) >> 6; // extensão de sinal de 26 bits
                let aa = word & 2 != 0;
                let lk = word & 1 != 0;
                if lk {
                    self.lr = next;
                }
                let target = if aa { li as i64 as u64 } else { self.pc.wrapping_add(li as i64 as u64) };
                next = target;
            }
            _ => return Err(StepError::IllegalInstruction { pc: self.pc, word }),
        }
        self.pc = next;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put(mem: &mut FlatMemory, at: u64, words: &[u32]) {
        for (i, w) in words.iter().enumerate() {
            mem.write_u32(at + 4 * i as u64, *w);
        }
    }

    // addi r3, r0, 5  => opcode 14, rD=3, rA=0, SIMM=5
    fn addi(rd: u32, ra: u32, simm: i16) -> u32 {
        (14 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
    }

    #[test]
    fn addi_carrega_imediato() {
        let mut mem = FlatMemory::new(64);
        put(&mut mem, 0, &[addi(3, 0, 5)]);
        let mut ppu = Ppu::new(0);
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.gpr[3], 5);
        assert_eq!(ppu.pc, 4);
    }

    #[test]
    fn add_soma_registradores() {
        let mut mem = FlatMemory::new(64);
        // add r5, r3, r4 => opcode 31, rD=5, rA=3, rB=4, XO=266, OE=0, Rc=0
        let add = (31 << 26) | (5 << 21) | (3 << 16) | (4 << 11) | (266 << 1);
        put(&mut mem, 0, &[add]);
        let mut ppu = Ppu::new(0);
        ppu.gpr[3] = 40;
        ppu.gpr[4] = 2;
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.gpr[5], 42);
    }

    #[test]
    fn b_salta_relativo_e_bl_grava_lr() {
        let mut mem = FlatMemory::new(64);
        // b +8 (LI = 8, AA=0, LK=0), depois bl +8 (LK=1)
        put(&mut mem, 0, &[(18 << 26) | 8]);
        let mut ppu = Ppu::new(0);
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.pc, 8);

        put(&mut mem, 8, &[(18 << 26) | 8 | 1]);
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.pc, 16);
        assert_eq!(ppu.lr, 12);
    }

    #[test]
    fn instrucao_desconhecida_retorna_erro() {
        let mut mem = FlatMemory::new(16);
        put(&mut mem, 0, &[0xffff_ffff]);
        let mut ppu = Ppu::new(0);
        assert!(matches!(
            ppu.step(&mut mem),
            Err(StepError::IllegalInstruction { pc: 0, .. })
        ));
    }
}
