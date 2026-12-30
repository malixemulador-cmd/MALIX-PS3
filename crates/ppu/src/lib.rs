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
            // mulli rD, rA, SIMM (low 64 bits)
            7 => self.gpr[rd] = (self.gpr[ra] as i64).wrapping_mul(simm) as u64,
            // subfic rD, rA, SIMM: rD = SIMM - rA
            8 => self.gpr[rd] = (simm as u64).wrapping_sub(self.gpr[ra]),
            // oris rA, rS, UIMM << 16
            25 => self.gpr[ra] = self.gpr[rd] | ((imm as u64) << 16),
            // xori rA, rS, UIMM
            26 => self.gpr[ra] = self.gpr[rd] ^ imm as u64,
            // xoris rA, rS, UIMM << 16
            27 => self.gpr[ra] = self.gpr[rd] ^ ((imm as u64) << 16),
            // andi. rA, rS, UIMM (sempre atualiza CR0)
            28 => {
                let r = self.gpr[rd] & imm as u64;
                self.gpr[ra] = r;
                self.set_cr_field(0, (r as i64) < 0, (r as i64) > 0, r == 0);
            }
            // andis. rA, rS, UIMM << 16 (sempre atualiza CR0)
            29 => {
                let r = self.gpr[rd] & ((imm as u64) << 16);
                self.gpr[ra] = r;
                self.set_cr_field(0, (r as i64) < 0, (r as i64) > 0, r == 0);
            }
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
            // Formato X e XO, opcode 31. O campo XO de 10 bits ignora o bit OE dos
            // formatos XO (add/addo, subf/subfo...): OE=1 é tratado como OE=0.
            // Rc (bit 0) atualiza CR0 nas formas de registro.
            31 => {
                let xo = (word >> 1) & 0x3ff;
                let rc = word & 1 != 0;
                let (s_val, a, b) = (self.gpr[rd], self.gpr[ra], self.gpr[rb]);
                let ea = base(self).wrapping_add(b);
                let resultado: Option<(usize, u64)> = match xo {
                    // cmp BF, L, rA, rB (com sinal)
                    0 => {
                        let (a, b) = (a as i64, b as i64);
                        self.set_cr_field((rd >> 2) as u32, a < b, a > b, a == b);
                        None
                    }
                    // cmpl BF, L, rA, rB (sem sinal)
                    32 => {
                        self.set_cr_field((rd >> 2) as u32, a < b, a > b, a == b);
                        None
                    }
                    // lwzx rD, rA, rB
                    23 => {
                        self.gpr[rd] = mem.read_u32(ea) as u64;
                        None
                    }
                    // stwx rS, rA, rB
                    151 => {
                        mem.write_u32(ea, s_val as u32);
                        None
                    }
                    // add rD, rA, rB
                    266 => Some((rd, a.wrapping_add(b))),
                    // subf rD, rA, rB: rD = rB - rA
                    40 => Some((rd, b.wrapping_sub(a))),
                    // neg rD, rA
                    104 => Some((rd, (a as i64).wrapping_neg() as u64)),
                    // mullw rD, rA, rB: produto dos 32 bits baixos, estendido com sinal
                    235 => Some((rd, (a as i32).wrapping_mul(b as i32) as i64 as u64)),
                    // divw rD, rA, rB: quociente de 32 bits com sinal (0 se divisor 0 ou overflow)
                    491 => Some((rd, dividir_w(a as i32, b as i32))),
                    // and rA, rS, rB
                    28 => Some((ra, s_val & b)),
                    // andc rA, rS, rB
                    60 => Some((ra, s_val & !b)),
                    // or rA, rS, rB
                    444 => Some((ra, s_val | b)),
                    // orc rA, rS, rB
                    412 => Some((ra, s_val | !b)),
                    // xor rA, rS, rB
                    316 => Some((ra, s_val ^ b)),
                    // eqv rA, rS, rB
                    284 => Some((ra, !(s_val ^ b))),
                    // nand rA, rS, rB
                    476 => Some((ra, !(s_val & b))),
                    // nor rA, rS, rB
                    124 => Some((ra, !(s_val | b))),
                    // slw rA, rS, rB (32 bits)
                    24 => Some((ra, slw(s_val, b))),
                    // srw rA, rS, rB (32 bits)
                    536 => Some((ra, srw(s_val, b))),
                    // sraw rA, rS, rB (32 bits, com sinal)
                    792 => Some((ra, sraw(s_val, b))),
                    // srawi rA, rS, SH (SH no campo rB)
                    824 => Some((ra, srawi(s_val, rb as u32))),
                    // cntlzw rA, rS
                    26 => Some((ra, (s_val as u32).leading_zeros() as u64)),
                    // extsh rA, rS
                    922 => Some((ra, s_val as u16 as i16 as i64 as u64)),
                    // extsb rA, rS
                    954 => Some((ra, s_val as u8 as i8 as i64 as u64)),
                    _ => return Err(illegal),
                };
                if let Some((alvo, valor)) = resultado {
                    self.gpr[alvo] = valor;
                    if rc {
                        self.set_cr_field(0, (valor as i64) < 0, (valor as i64) > 0, valor == 0);
                    }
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

/// Divisão com sinal de 32 bits. Divisor zero ou MIN/-1 devolvem 0 (resultado indefinido no manual).
fn dividir_w(a: i32, b: i32) -> u64 {
    if b == 0 || (a == i32::MIN && b == -1) {
        0
    } else {
        (a / b) as i64 as u64
    }
}

/// slw: desloca os 32 bits baixos à esquerda por rB[58..63]; 0 se o deslocamento for >= 32.
fn slw(s: u64, b: u64) -> u64 {
    let n = b & 0x3f;
    if n & 0x20 != 0 { 0 } else { ((s as u32) << n) as u64 }
}

/// srw: desloca os 32 bits baixos à direita por rB[58..63]; 0 se o deslocamento for >= 32.
fn srw(s: u64, b: u64) -> u64 {
    let n = b & 0x3f;
    if n & 0x20 != 0 { 0 } else { ((s as u32) >> n) as u64 }
}

/// sraw: deslocamento aritmético de 32 bits; além de 31, preenche com o bit de sinal.
fn sraw(s: u64, b: u64) -> u64 {
    let n = (b & 0x3f) as u32;
    let a = s as u32 as i32;
    (a >> n.min(31)) as i64 as u64
}

/// srawi: deslocamento aritmético de 32 bits por uma constante de 0 a 31.
fn srawi(s: u64, sh: u32) -> u64 {
    ((s as u32 as i32) >> (sh & 0x1f)) as i64 as u64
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

    /// Forma X/XO: opcode 31, rD (rS), rA, rB, XO e Rc.
    fn xf(xo: u32, rd: u32, ra: u32, rb: u32, rc: bool) -> u32 {
        (31 << 26) | (rd << 21) | (ra << 16) | (rb << 11) | (xo << 1) | rc as u32
    }

    /// Executa uma instrução com registradores pré-carregados e devolve o estado final.
    fn exec(word: u32, regs: &[(usize, u64)]) -> Ppu {
        let mut mem = FlatMemory::new(64);
        put(&mut mem, 0, &[word]);
        let mut ppu = Ppu::new(0);
        for &(r, v) in regs {
            ppu.gpr[r] = v;
        }
        ppu.step(&mut mem).unwrap();
        ppu
    }

    #[test]
    fn logica_and_or_xor() {
        let r = [(3, 0xf0f0), (4, 0xff00)];
        assert_eq!(exec(xf(28, 3, 5, 4, false), &r).gpr[5], 0xf000); // and
        assert_eq!(exec(xf(444, 3, 5, 4, false), &r).gpr[5], 0xfff0); // or
        assert_eq!(exec(xf(316, 3, 5, 4, false), &r).gpr[5], 0x0ff0); // xor
        assert_eq!(exec(xf(124, 3, 5, 4, false), &r).gpr[5], !0xfff0u64); // nor
    }

    #[test]
    fn subf_calcula_rb_menos_ra() {
        let ppu = exec(xf(40, 5, 3, 4, false), &[(3, 3), (4, 10)]);
        assert_eq!(ppu.gpr[5], 7);
    }

    #[test]
    fn neg_inverte_o_sinal() {
        let ppu = exec(xf(104, 5, 3, 0, false), &[(3, 9)]);
        assert_eq!(ppu.gpr[5] as i64, -9);
    }

    #[test]
    fn mullw_e_divw_com_sinal() {
        let ppu = exec(xf(235, 5, 3, 4, false), &[(3, 6), (4, (-7i64) as u64)]);
        assert_eq!(ppu.gpr[5] as i64, -42);
        let ppu = exec(xf(491, 5, 3, 4, false), &[(3, 17), (4, 5)]);
        assert_eq!(ppu.gpr[5], 3);
        // divisão por zero não derruba o emulador
        let ppu = exec(xf(491, 5, 3, 4, false), &[(3, 17), (4, 0)]);
        assert_eq!(ppu.gpr[5], 0);
    }

    #[test]
    fn deslocamentos_de_32_bits() {
        assert_eq!(exec(xf(24, 3, 5, 4, false), &[(3, 1), (4, 4)]).gpr[5], 16); // slw
        assert_eq!(exec(xf(536, 3, 5, 4, false), &[(3, 0x80), (4, 4)]).gpr[5], 8); // srw
        assert_eq!(exec(xf(24, 3, 5, 4, false), &[(3, 1), (4, 32)]).gpr[5], 0); // >= 32 zera
        let neg = (-16i32) as u32 as u64;
        assert_eq!(exec(xf(792, 3, 5, 4, false), &[(3, neg), (4, 2)]).gpr[5] as i64, -4); // sraw
        assert_eq!(exec(xf(824, 3, 5, 2, false), &[(3, neg)]).gpr[5] as i64, -4); // srawi
    }

    #[test]
    fn cntlzw_extsb_extsh() {
        assert_eq!(exec(xf(26, 3, 5, 0, false), &[(3, 1)]).gpr[5], 31);
        assert_eq!(exec(xf(954, 3, 5, 0, false), &[(3, 0x80)]).gpr[5] as i64, -128);
        assert_eq!(exec(xf(922, 3, 5, 0, false), &[(3, 0x8000)]).gpr[5] as i64, -32768);
    }

    #[test]
    fn rc_atualiza_cr0() {
        // and. com resultado zero marca EQ em CR0 (bit 2).
        let ppu = exec(xf(28, 3, 5, 4, true), &[(3, 0xf0), (4, 0x0f)]);
        assert!(ppu.cr_bit(2));
        assert!(!ppu.cr_bit(1));
    }

    #[test]
    fn imediatas_mulli_subfic_andi_xoris() {
        let mulli = (7 << 26) | (5 << 21) | (3 << 16) | (-2i16 as u16 as u32);
        assert_eq!(exec(mulli, &[(3, 3)]).gpr[5] as i64, -6);
        let subfic = (8 << 26) | (5 << 21) | (3 << 16) | 10;
        assert_eq!(exec(subfic, &[(3, 4)]).gpr[5], 6);
        // andi. r5, r3, 0x0f com r3 = 0xff => 0x0f, GT em CR0
        let andi = (28 << 26) | (3 << 21) | (5 << 16) | 0x0f;
        let ppu = exec(andi, &[(3, 0xff)]);
        assert_eq!(ppu.gpr[5], 0x0f);
        assert!(ppu.cr_bit(1));
        let xoris = (27 << 26) | (3 << 21) | (5 << 16) | 0x0001;
        assert_eq!(exec(xoris, &[(3, 0)]).gpr[5], 0x10000);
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
