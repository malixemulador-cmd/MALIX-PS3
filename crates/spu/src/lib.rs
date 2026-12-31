//! Núcleo SPU (Synergistic Processing Unit) do Cell. Interpretador mínimo:
//! 128 registradores de 128 bits, memória local de 256 KiB, mailboxes via canais
//! (rdch/wrch) e um subconjunto de instruções. Operações escalares usam o slot preferencial.

use std::collections::VecDeque;

pub const LOCAL_STORE_SIZE: usize = 256 * 1024;

/// Canal de leitura da mailbox de entrada (preenchida pelo orquestrador).
pub const CH_IN_MBOX: u32 = 29;
/// Canal de escrita da mailbox de saída (lida pelo orquestrador).
pub const CH_OUT_MBOX: u32 = 28;
/// Profundidade da mailbox de entrada, como no hardware (4 entradas).
pub const IN_MBOX_DEPTH: usize = 4;
/// Profundidade da mailbox de saída, como no hardware (1 entrada).
pub const OUT_MBOX_DEPTH: usize = 1;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepError {
    IllegalInstruction { pc: u32, word: u32 },
    UnsupportedChannel { pc: u32, channel: u32 },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Step {
    Executed,
    /// Instrução bloqueada (ex.: leitura de mailbox vazia). O PC não avança.
    Stalled,
}

pub struct Spu {
    /// Registradores de 128 bits, como 4 palavras de 32 bits (lane 0 = mais significativa).
    pub regs: [[u32; 4]; 128],
    /// Memória local (LS), endereçada em bytes, big-endian.
    pub ls: Vec<u8>,
    pub pc: u32,
    pub in_mbox: VecDeque<u32>,
    pub out_mbox: VecDeque<u32>,
}

impl Spu {
    pub fn new(entry: u32) -> Self {
        Self {
            regs: [[0; 4]; 128],
            ls: vec![0; LOCAL_STORE_SIZE],
            pc: entry,
            in_mbox: VecDeque::with_capacity(IN_MBOX_DEPTH),
            out_mbox: VecDeque::with_capacity(OUT_MBOX_DEPTH),
        }
    }

    /// Endereço de quadword: alinhado a 16 bytes e dentro da LS.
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
    pub fn step(&mut self) -> Result<Step, StepError> {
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

        if op11 == 0x00d {
            // rdch rT, CH: lê canal; bloqueia se a mailbox de entrada estiver vazia
            let ch = ra as u32;
            if ch != CH_IN_MBOX {
                return Err(StepError::UnsupportedChannel { pc: self.pc, channel: ch });
            }
            match self.in_mbox.pop_front() {
                Some(v) => self.regs[rt] = [v, 0, 0, 0],
                None => return Ok(Step::Stalled),
            }
        } else if op11 == 0x10d {
            // wrch CH, rT: escreve canal; bloqueia se a mailbox de saída estiver cheia
            let ch = ra as u32;
            if ch != CH_OUT_MBOX {
                return Err(StepError::UnsupportedChannel { pc: self.pc, channel: ch });
            }
            if self.out_mbox.len() >= OUT_MBOX_DEPTH {
                return Ok(Step::Stalled);
            }
            self.out_mbox.push_back(self.regs[rt][0]);
        } else if op9 == 0x81 {
            // il rT, I16: carrega imediato em todas as palavras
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
        } else if op11 == 0x040 {
            // sf rT, rA, rB: subtração de palavras (rT = rB - rA). (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| y[i].wrapping_sub(x[i]));
        } else if op11 == 0x0c1 {
            // and rT, rA, rB (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| x[i] & y[i]);
        } else if op11 == 0x041 {
            // or rT, rA, rB (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| x[i] | y[i]);
        } else if op11 == 0x241 {
            // xor rT, rA, rB (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| x[i] ^ y[i]);
        } else if op11 == 0x049 {
            // nor rT, rA, rB (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| !(x[i] | y[i]));
        } else if op11 == 0x001 {
            // lnop: não faz nada, usado para alinhamento (a confirmar)
        } else if op8 == 0x0c {
            // sfi rT, rA, I10: rT = I10 - rA (a confirmar)
            let x = self.regs[ra];
            let v = i10 as u32;
            self.regs[rt] = std::array::from_fn(|i| v.wrapping_sub(x[i]));
        } else if op8 == 0x14 {
            // andi rT, rA, I10 (a confirmar)
            let x = self.regs[ra];
            let v = i10 as u32;
            self.regs[rt] = std::array::from_fn(|i| x[i] & v);
        } else if op8 == 0x04 {
            // ori rT, rA, I10 (a confirmar)
            let x = self.regs[ra];
            let v = i10 as u32;
            self.regs[rt] = std::array::from_fn(|i| x[i] | v);
        } else if op9 == 0x083 {
            // ilh rT, I16: metade de 16 bits repetida em cada halfword (a confirmar)
            let h = (i16v as u32) & 0xffff;
            self.regs[rt] = [(h << 16) | h; 4];
        } else if op9 == 0x082 {
            // ilhu rT, I16: carrega I16 na metade alta de cada palavra (a confirmar)
            let v = ((i16v as u32) & 0xffff) << 16;
            self.regs[rt] = [v; 4];
        } else if op9 == 0x064 {
            // br I16: desvio relativo em palavras, a partir do PC (a confirmar)
            self.pc = self.pc.wrapping_add((i16v << 2) as u32);
            return Ok(Step::Executed);
        } else if op9 == 0x040 || op9 == 0x042 {
            // brz / brnz rT, I16: desvio se a palavra preferencial é zero / não zero (a confirmar)
            let taken = (self.regs[rt][0] == 0) == (op9 == 0x040);
            if taken {
                self.pc = self.pc.wrapping_add((i16v << 2) as u32);
                return Ok(Step::Executed);
            }
        } else if op11 == 0x1a8 {
            // bi rA: desvio indireto para o endereço em rA (alinhado a 4) (a confirmar)
            self.pc = self.regs[ra][0] & !3;
            return Ok(Step::Executed);
        } else if op11 == 0x3c0 {
            // ceq rT, rA, rB: palavras iguais viram todos os bits em 1 (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| if x[i] == y[i] { u32::MAX } else { 0 });
        } else if op11 == 0x240 {
            // cgt rT, rA, rB: comparação com sinal, palavra a palavra (a confirmar)
            let (x, y) = (self.regs[ra], self.regs[rb]);
            self.regs[rt] = std::array::from_fn(|i| if (x[i] as i32) > (y[i] as i32) { u32::MAX } else { 0 });
        } else if op8 == 0x7c {
            // ceqi rT, rA, I10 (a confirmar)
            let x = self.regs[ra];
            let v = i10 as u32;
            self.regs[rt] = std::array::from_fn(|i| if x[i] == v { u32::MAX } else { 0 });
        } else if op8 == 0x4c {
            // cgti rT, rA, I10: comparação com sinal contra imediato (a confirmar)
            let x = self.regs[ra];
            let v = i10;
            self.regs[rt] = std::array::from_fn(|i| if (x[i] as i32) > v { u32::MAX } else { 0 });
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
        Ok(Step::Executed)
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
    fn rdch(rt: u32, ch: u32) -> u32 {
        (0x00d << 21) | (ch << 7) | rt
    }
    fn wrch(ch: u32, rt: u32) -> u32 {
        (0x10d << 21) | (ch << 7) | rt
    }

    #[test]
    fn il_preenche_todas_as_palavras() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[il(5, -2)]);
        assert_eq!(spu.step(), Ok(Step::Executed));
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
        let stqd = (0x24 << 24) | (1 << 7) | 2;
        let lqd = (0x34 << 24) | (1 << 7) | 4;
        put(&mut spu, 0, &[il(1, 0x100), il(2, 7), stqd, lqd]);
        // il r1 usa 0x100 como endereço base; ajustamos para o quadword de LS
        for _ in 0..4 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[4], [7; 4]);
    }

    #[test]
    fn rdch_bloqueia_com_mailbox_vazia_e_continua_quando_chega_dado() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[rdch(3, CH_IN_MBOX)]);
        assert_eq!(spu.step(), Ok(Step::Stalled));
        assert_eq!(spu.pc, 0);
        spu.in_mbox.push_back(99);
        assert_eq!(spu.step(), Ok(Step::Executed));
        assert_eq!(spu.regs[3][0], 99);
        assert_eq!(spu.pc, 4);
    }

    #[test]
    fn wrch_bloqueia_quando_mailbox_de_saida_cheia() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[wrch(CH_OUT_MBOX, 3), wrch(CH_OUT_MBOX, 3)]);
        spu.regs[3] = [7, 0, 0, 0];
        assert_eq!(spu.step(), Ok(Step::Executed));
        assert_eq!(spu.step(), Ok(Step::Stalled));
        assert_eq!(spu.out_mbox.pop_front(), Some(7));
        assert_eq!(spu.step(), Ok(Step::Executed));
    }

    #[test]
    fn canal_nao_suportado_retorna_erro() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[rdch(3, 5)]);
        assert_eq!(
            spu.step(),
            Err(StepError::UnsupportedChannel { pc: 0, channel: 5 })
        );
    }

    fn ri10(op8: u32, rt: u32, ra: u32, imm: i16) -> u32 {
        (op8 << 24) | (((imm as u16 as u32) & 0x3ff) << 14) | (ra << 7) | rt
    }

    fn rr(op11: u32, rt: u32, ra: u32, rb: u32) -> u32 {
        (op11 << 21) | (rb << 14) | (ra << 7) | rt
    }

    fn ri16(op9: u32, rt: u32, imm: i16) -> u32 {
        (op9 << 23) | ((imm as u16 as u32) << 7) | rt
    }

    #[test]
    fn sf_subtrai_rb_menos_ra() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[il(1, 3), il(2, 10), rr(0x040, 3, 1, 2)]);
        for _ in 0..3 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[3], [7; 4]);
    }

    #[test]
    fn logicas_rr_operam_lane_a_lane() {
        let mut spu = Spu::new(0);
        put(
            &mut spu,
            0,
            &[il(1, 0x0f), il(2, 0x3c), rr(0x0c1, 3, 1, 2), rr(0x041, 4, 1, 2), rr(0x241, 5, 1, 2)],
        );
        for _ in 0..5 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[3], [0x0c; 4]); // and
        assert_eq!(spu.regs[4], [0x3f; 4]); // or
        assert_eq!(spu.regs[5], [0x33; 4]); // xor
    }

    #[test]
    fn ilhu_e_ilh_carregam_metades() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[ri16(0x082, 3, 0x1234), ri16(0x083, 4, 0x0056)]);
        spu.step().unwrap();
        spu.step().unwrap();
        assert_eq!(spu.regs[3], [0x1234_0000; 4]);
        assert_eq!(spu.regs[4], [0x0056_0056; 4]);
    }

    #[test]
    fn br_salta_relativo_em_palavras() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[ri16(0x064, 0, 2)]);
        spu.step().unwrap();
        assert_eq!(spu.pc, 8);
    }

    #[test]
    fn brz_e_brnz_decidem_pela_palavra_preferencial() {
        // brz r3, +2: salta se r3 == 0
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[ri16(0x040, 3, 2)]);
        spu.step().unwrap();
        assert_eq!(spu.pc, 8);

        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[ri16(0x040, 3, 2)]);
        spu.regs[3] = [1, 0, 0, 0];
        spu.step().unwrap();
        assert_eq!(spu.pc, 4);

        // brnz r3, +2: salta se r3 != 0
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[ri16(0x042, 3, 2)]);
        spu.regs[3] = [1, 0, 0, 0];
        spu.step().unwrap();
        assert_eq!(spu.pc, 8);
    }

    #[test]
    fn bi_salta_para_o_endereco_em_ra() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[rr(0x1a8, 0, 5, 0)]);
        spu.regs[5] = [0x100, 0, 0, 0];
        spu.step().unwrap();
        assert_eq!(spu.pc, 0x100);
    }

    #[test]
    fn comparacoes_produzem_mascaras_por_palavra() {
        let mut spu = Spu::new(0);
        put(
            &mut spu,
            0,
            &[il(1, 5), il(2, 5), il(3, 9), rr(0x3c0, 4, 1, 2), rr(0x240, 5, 3, 1), ri10(0x7c, 6, 1, 5), ri10(0x4c, 7, 1, 4)],
        );
        for _ in 0..7 {
            spu.step().unwrap();
        }
        assert_eq!(spu.regs[4], [u32::MAX; 4]); // 5 == 5
        assert_eq!(spu.regs[5], [u32::MAX; 4]); // 9 > 5
        assert_eq!(spu.regs[6], [u32::MAX; 4]); // 5 == 5 (imediato)
        assert_eq!(spu.regs[7], [u32::MAX; 4]); // 5 > 4 (imediato)
    }

    #[test]
    fn instrucao_desconhecida_retorna_erro() {
        let mut spu = Spu::new(0);
        put(&mut spu, 0, &[0xffff_ffff]);
        assert!(matches!(spu.step(), Err(StepError::IllegalInstruction { pc: 0, .. })));
    }
}
