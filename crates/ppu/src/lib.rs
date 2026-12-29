//! Núcleo PPU (PowerPC 64, Cell). Interpretador com um subconjunto de instruções:
//! aritmética, lógica, carga/armazenamento, comparação e desvios condicionais.
//! Campos de instrução são extraídos com deslocamentos sobre `u32` (bit 0 = MSB do opcode).

/// Acesso à memória do PS3, abstraído para permitir testes com memória simples.
pub trait Memory {
    /// Tamanho da memória endereçável, em bytes.
    fn size(&self) -> u64;
    fn read_u8(&self, addr: u64) -> u8;
    fn read_u16(&self, addr: u64) -> u16;
    fn read_u32(&self, addr: u64) -> u32;
    fn write_u8(&mut self, addr: u64, value: u8);
    fn write_u16(&mut self, addr: u64, value: u16);
    fn write_u32(&mut self, addr: u64, value: u32);
}

/// Memória plana big-endian, para testes e para o carregador inicial.
pub struct FlatMemory {
    bytes: Vec<u8>,
}

impl FlatMemory {
    pub fn new(size: usize) -> Self {
        Self { bytes: vec![0; size] }
    }

    /// Tamanho da RAM em bytes.
    pub fn bytes_len(&self) -> usize {
        self.bytes.len()
    }

    fn slice<const N: usize>(&self, addr: u64) -> [u8; N] {
        let a = addr as usize;
        self.bytes[a..a + N].try_into().unwrap()
    }

    fn store<const N: usize>(&mut self, addr: u64, data: [u8; N]) {
        let a = addr as usize;
        self.bytes[a..a + N].copy_from_slice(&data);
    }
}

impl Memory for FlatMemory {
    fn size(&self) -> u64 {
        self.bytes.len() as u64
    }
    fn read_u8(&self, addr: u64) -> u8 {
        self.slice::<1>(addr)[0]
    }
    fn read_u16(&self, addr: u64) -> u16 {
        u16::from_be_bytes(self.slice(addr))
    }
    fn read_u32(&self, addr: u64) -> u32 {
        u32::from_be_bytes(self.slice(addr))
    }
    fn write_u8(&mut self, addr: u64, value: u8) {
        self.store(addr, [value]);
    }
    fn write_u16(&mut self, addr: u64, value: u16) {
        self.store(addr, value.to_be_bytes());
    }
    fn write_u32(&mut self, addr: u64, value: u32) {
        self.store(addr, value.to_be_bytes());
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepError {
    IllegalInstruction { pc: u64, word: u32 },
}

pub struct Ppu {
    /// Ativado por `sc` (chamada de sistema). O chamador resolve e limpa o flag.
    pub syscall_pending: bool,
    pub gpr: [u64; 32],
    /// Registrador de condição: 8 campos de 4 bits (LT, GT, EQ, SO), CR0 nos bits mais altos.
    pub cr: u32,
    pub pc: u64,
    pub lr: u64,
    pub ctr: u64,
}

impl Ppu {
    pub fn new(entry: u64) -> Self {
        Self { syscall_pending: false, gpr: [0; 32], cr: 0, pc: entry, lr: 0, ctr: 0 }
    }

    /// Lê o bit `i` do CR (0 = CR0.LT, 1 = CR0.GT, ... 31 = CR7.SO).
    fn cr_bit(&self, i: u32) -> bool {
        (self.cr >> (31 - i)) & 1 == 1
    }

    /// Grava o campo de CR `field` (0..=7) com os bits LT, GT, EQ de uma comparação.
    fn set_cr_field(&mut self, field: u32, lt: bool, gt: bool, eq: bool) {
        let nibble = ((lt as u32) << 3) | ((gt as u32) << 2) | ((eq as u32) << 1);
        let shift = 28 - 4 * field;
        self.cr = (self.cr & !(0xf << shift)) | (nibble << shift);
    }

    /// Executa uma instrução no PC atual.
    pub fn step(&mut self, mem: &mut impl Memory) -> Result<(), StepError> {
        let word = mem.read_u32(self.pc);
        let illegal = StepError::IllegalInstruction { pc: self.pc, word };
        let opcode = word >> 26;
        let rd = ((word >> 21) & 0x1f) as usize;
        let ra = ((word >> 16) & 0x1f) as usize;
        let rb = ((word >> 11) & 0x1f) as usize;
        let imm = word & 0xffff;
        let simm = (imm as u16 as i16) as i64;
        let base = |ppu: &Ppu| if ra == 0 { 0 } else { ppu.gpr[ra] };

        let mut next = self.pc.wrapping_add(4);
        match opcode {
            // addi rD, rA, SIMM
            14 => self.gpr[rd] = base(self).wrapping_add(simm as u64),
            // addis rD, rA, SIMM << 16
            15 => self.gpr[rd] = base(self).wrapping_add((simm << 16) as u64),
            // cmpli BF, L, rA, UIMM (sem sinal)
            10 => {
                let a = self.gpr[ra];
                let b = imm as u64;
                self.set_cr_field((rd >> 2) as u32, a < b, a > b, a == b);
            }
            // cmpi BF, L, rA, SIMM (com sinal)
            11 => {
                let a = self.gpr[ra] as i64;
                self.set_cr_field((rd >> 2) as u32, a < simm, a > simm, a == simm);
            }
            // ori rA, rS, UIMM (rd é rS)
            24 => self.gpr[ra] = self.gpr[rd] | imm as u64,
            // Loads e stores: EA = (rA|0) + d
            32 => self.gpr[rd] = mem.read_u32(base(self).wrapping_add(simm as u64)) as u64,
            34 => self.gpr[rd] = mem.read_u8(base(self).wrapping_add(simm as u64)) as u64,
            40 => self.gpr[rd] = mem.read_u16(base(self).wrapping_add(simm as u64)) as u64,
            36 => mem.write_u32(base(self).wrapping_add(simm as u64), self.gpr[rd] as u32),
            38 => mem.write_u8(base(self).wrapping_add(simm as u64), self.gpr[rd] as u8),
            44 => mem.write_u16(base(self).wrapping_add(simm as u64), self.gpr[rd] as u16),
            // sc: chamada de sistema (LEV = 0). A resolução é feita pelo chamador.
            17 if word == 0x4400_0002 => self.syscall_pending = true,
            // Desvio condicional: bc BO, BI, BD
            16 => {
                let bd = ((word & 0xfffc) as u16 as i16) as i64;
                let aa = word & 2 != 0;
                let lk = word & 1 != 0;
                if self.branch_taken(rd as u32, ra as u32, mem) {
                    if lk {
                        self.lr = next;
                    }
                    next = if aa { bd as u64 } else { self.pc.wrapping_add(bd as u64) };
                }
            }
            // Desvios para LR/CTR, XL-form (opcode 19).
            19 => {
                let xo = (word >> 1) & 0x3ff;
                let lk = word & 1 != 0;
                match xo {
                    // bclr BO, BI: alvo = LR
                    16 => {
                        if self.branch_taken(rd as u32, ra as u32, mem) {
                            let target = self.lr & !3;
                            if lk {
                                self.lr = next;
                            }
                            next = target;
                        }
                    }
                    // bcctr BO, BI: alvo = CTR (condição sobre CR apenas, sem CTR)
                    528 => {
                        if (rd & 0x10 != 0) || (self.cr_bit(ra as u32) == (rd & 0x08 != 0)) {
                            let target = self.ctr & !3;
                            if lk {
                                self.lr = next;
                            }
                            next = target;
                        }
                    }
                    _ => return Err(illegal),
                }
            }
            // b / bl
            18 => {
                let li = (word & 0x03ff_fffc) as i32;
                let li = ((li << 6) >> 6) as i64; // extensão de sinal de 26 bits
                let aa = word & 2 != 0;
                let lk = word & 1 != 0;
                if lk {
                    self.lr = next;
                }
                next = if aa { li as u64 } else { self.pc.wrapping_add(li as u64) };
            }
            // Formato X, opcode 31
            31 => {
                let xo = (word >> 1) & 0x3ff;
                match xo {
                    // add rD, rA, rB
                    266 => self.gpr[rd] = self.gpr[ra].wrapping_add(self.gpr[rb]),
                    // cmp BF, L, rA, rB (com sinal)
                    0 => {
                        let (a, b) = (self.gpr[ra] as i64, self.gpr[rb] as i64);
                        self.set_cr_field((rd >> 2) as u32, a < b, a > b, a == b);
                    }
                    // cmpl BF, L, rA, rB (sem sinal)
                    32 => {
                        let (a, b) = (self.gpr[ra], self.gpr[rb]);
                        self.set_cr_field((rd >> 2) as u32, a < b, a > b, a == b);
                    }
                    // lwzx rD, rA, rB
                    23 => {
                        self.gpr[rd] = mem.read_u32(base(self).wrapping_add(self.gpr[rb])) as u64;
                    }
                    // stwx rS, rA, rB
                    151 => mem.write_u32(base(self).wrapping_add(self.gpr[rb]), self.gpr[rd] as u32),
                    _ => return Err(illegal),
                }
            }
            _ => return Err(illegal),
        }
        self.pc = next;
        Ok(())
    }

    /// Avalia BO/BI de um desvio condicional. Decrementa CTR quando BO pede.
    /// BO bit 0x04: não decrementa CTR. BO bit 0x02: ramo se CTR == 0. BO bit 0x10: ignora CR.
    /// BO bit 0x08: ramo se o bit de CR for verdadeiro.
    fn branch_taken(&mut self, bo: u32, bi: u32, _mem: &impl Memory) -> bool {
        let ctr_ok = if bo & 0x04 != 0 {
            true
        } else {
            self.ctr = self.ctr.wrapping_sub(1);
            (self.ctr != 0) != (bo & 0x02 != 0)
        };
        let cond_ok = bo & 0x10 != 0 || self.cr_bit(bi) == (bo & 0x08 != 0);
        ctr_ok && cond_ok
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

    fn addi(rd: u32, ra: u32, simm: i16) -> u32 {
        (14 << 26) | (rd << 21) | (ra << 16) | (simm as u16 as u32)
    }

    fn cmpi(bf: u32, ra: u32, simm: i16) -> u32 {
        (11 << 26) | (bf << 23) | (ra << 16) | (simm as u16 as u32)
    }

    /// bc BO, BI, BD (BD em bytes, relativo)
    fn bc(bo: u32, bi: u32, bd: i16) -> u32 {
        (16 << 26) | (bo << 21) | (bi << 16) | (bd as u16 as u32 & 0xfffc)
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
    fn stw_e_lwz_fazem_ida_e_volta() {
        let mut mem = FlatMemory::new(64);
        // stw r3, 16(r0) => opcode 36, rS=3, rA=0, d=16
        let stw = (36 << 26) | (3 << 21) | 16;
        // lwz r4, 16(r0) => opcode 32, rD=4, rA=0, d=16
        let lwz = (32 << 26) | (4 << 21) | 16;
        put(&mut mem, 0, &[stw, lwz]);
        let mut ppu = Ppu::new(0);
        ppu.gpr[3] = 0xdead_beef;
        ppu.step(&mut mem).unwrap();
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.gpr[4], 0xdead_beef);
    }

    #[test]
    fn beq_toma_o_desvio_quando_igual() {
        let mut mem = FlatMemory::new(64);
        // cmpi cr0, r3, 7 ; beq +8 (BO=12 = branch se verdadeiro, BI=2 = EQ de CR0)
        put(&mut mem, 0, &[cmpi(0, 3, 7), bc(12, 2, 8)]);
        let mut ppu = Ppu::new(0);
        ppu.gpr[3] = 7;
        ppu.step(&mut mem).unwrap();
        ppu.step(&mut mem).unwrap();
        // bc está em 4 e BD = +8, então o alvo é 12.
        assert_eq!(ppu.pc, 12);
    }

    #[test]
    fn beq_nao_toma_quando_diferente() {
        let mut mem = FlatMemory::new(64);
        put(&mut mem, 0, &[cmpi(0, 3, 7), bc(12, 2, 8)]);
        let mut ppu = Ppu::new(0);
        ppu.gpr[3] = 1;
        ppu.step(&mut mem).unwrap();
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.pc, 8);
    }

    #[test]
    fn bdnz_faz_laco_pelo_ctr() {
        let mut mem = FlatMemory::new(64);
        // addi r3, r3, 1 ; bdnz -4 (BO=16 = decrementa CTR e ramifica se CTR != 0)
        put(&mut mem, 0, &[addi(3, 3, 1), bc(16, 0, -4)]);
        let mut ppu = Ppu::new(0);
        ppu.ctr = 3;
        for _ in 0..6 {
            ppu.step(&mut mem).unwrap();
        }
        assert_eq!(ppu.gpr[3], 3);
        assert_eq!(ppu.ctr, 0);
    }

    #[test]
    fn bclr_retorna_para_lr() {
        let mut mem = FlatMemory::new(64);
        // bclr BO=20 (sempre), BI=0 => opcode 19, XO=16
        let bclr = (19 << 26) | (20 << 21) | (16 << 1);
        put(&mut mem, 0, &[bclr]);
        let mut ppu = Ppu::new(0);
        ppu.lr = 0x40;
        ppu.step(&mut mem).unwrap();
        assert_eq!(ppu.pc, 0x40);
    }

    #[test]
    fn sc_marca_chamada_pendente_e_avanca() {
        let mut mem = FlatMemory::new(64);
        put(&mut mem, 0, &[0x4400_0002]);
        let mut ppu = Ppu::new(0);
        ppu.step(&mut mem).unwrap();
        assert!(ppu.syscall_pending);
        assert_eq!(ppu.pc, 4);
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
