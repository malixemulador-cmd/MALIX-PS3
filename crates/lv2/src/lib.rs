//! Camada de sistema mínima (LV2): despacho de chamadas de sistema e um punhado de chamadas.
//!
//! ATENÇÃO: os números das chamadas abaixo são **a confirmar** com documentação de LV2.
//! Eles estão aqui para o despacho e os testes funcionarem; devem ser verificados antes de
//! qualquer uso com binários reais.

use malix_ppu::Memory;

pub mod heap;

/// Chamada de sistema que devolve o PID do processo. (a confirmar)
pub const SYS_PROCESS_GETPID: u64 = 1;
/// Chamada de sistema que encerra o processo. (a confirmar)
pub const SYS_PROCESS_EXIT: u64 = 22;
/// Chamada de sistema que escreve no terminal de depuração. (a confirmar)
pub const SYS_TTY_WRITE: u64 = 403;

/// Código devolvido para chamadas desconhecidas. Não é o valor oficial do LV2. (a confirmar)
pub const ENOSYS: u64 = 0x8001_0000_0000_0003;

/// Endereço inválido: o intervalo pedido não cabe na memória. (a confirmar)
pub const EFAULT: u64 = 0x8001_0000_0000_000E;

/// Verdadeiro se um valor u32 cabe no endereço `addr` dentro de `tamanho` bytes.
fn cabe_u32(addr: u64, tamanho: u64) -> bool {
    addr.checked_add(4).is_some_and(|f| f <= tamanho)
}

/// Limite de bytes copiados de uma escrita de terminal, para proteger a memória do host.
const TTY_MAX_LEN: u64 = 4096;

/// Estado da camada de sistema de um processo.
#[derive(Debug, Default)]
pub struct Lv2 {
    pid: u64,
    output: Vec<u8>,
    exit_code: Option<u64>,
}

impl Lv2 {
    pub fn new(pid: u64) -> Self {
        Self { pid, output: Vec::new(), exit_code: None }
    }

    /// Executa a chamada `number` com os argumentos `args` (r3..r10 na convenção do PowerPC).
    /// Devolve o valor para r3.
    pub fn dispatch(&mut self, number: u64, args: [u64; 8], mem: &mut impl Memory) -> u64 {
        match number {
            SYS_PROCESS_GETPID => self.pid,
            SYS_PROCESS_EXIT => {
                self.exit_code = Some(args[0]);
                0
            }
            SYS_TTY_WRITE => self.tty_write(args, mem),
            _ => ENOSYS,
        }
    }

    /// args: [canal, ponteiro, tamanho, ponteiro_para_quantidade_escrita]
    ///
    /// A quantidade escrita (u32) só é gravada se o ponteiro em args[3] for diferente de zero.
    fn tty_write(&mut self, args: [u64; 8], mem: &mut impl Memory) -> u64 {
        let ptr = args[1];
        let len = args[2].min(TTY_MAX_LEN);
        // O endereço vem do programa emulado: nunca pode derrubar o emulador.
        let fim = match ptr.checked_add(len) {
            Some(f) if f <= mem.size() => f,
            _ => return EFAULT,
        };
        let quantidade = args[3];
        if quantidade != 0 && !cabe_u32(quantidade, mem.size()) {
            return EFAULT;
        }
        for addr in ptr..fim {
            self.output.push(mem.read_u8(addr));
        }
        if quantidade != 0 {
            mem.write_u32(quantidade, len as u32);
        }
        len
    }

    /// Texto escrito no terminal de depuração até agora.
    pub fn output(&self) -> &[u8] {
        &self.output
    }

    /// Código de saída, se o processo já chamou `SYS_PROCESS_EXIT`.
    pub fn exit_code(&self) -> Option<u64> {
        self.exit_code
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use malix_ppu::FlatMemory;

    #[test]
    fn getpid_devolve_o_pid() {
        let mut mem = FlatMemory::new(16);
        let mut lv2 = Lv2::new(42);
        assert_eq!(lv2.dispatch(SYS_PROCESS_GETPID, [0; 8], &mut mem), 42);
    }

    #[test]
    fn tty_write_copia_do_ram() {
        let mut mem = FlatMemory::new(64);
        for (i, b) in b"oi".iter().enumerate() {
            mem.write_u8(10 + i as u64, *b);
        }
        let mut lv2 = Lv2::new(1);
        let n = lv2.dispatch(SYS_TTY_WRITE, [0, 10, 2, 0, 0, 0, 0, 0], &mut mem);
        assert_eq!(n, 2);
        assert_eq!(lv2.output(), b"oi");
    }

    #[test]
    fn tty_write_grava_quantidade_escrita() {
        let mut mem = FlatMemory::new(64);
        mem.write_u8(10, b'a');
        let mut lv2 = Lv2::new(1);
        lv2.dispatch(SYS_TTY_WRITE, [0, 10, 1, 40, 0, 0, 0, 0], &mut mem);
        assert_eq!(mem.read_u8(40), 0);
        assert_eq!(mem.read_u8(43), 1);
    }

    #[test]
    fn tty_write_com_ponteiro_de_quantidade_invalido_devolve_efault() {
        let mut mem = FlatMemory::new(64);
        let mut lv2 = Lv2::new(1);
        assert_eq!(lv2.dispatch(SYS_TTY_WRITE, [0, 10, 1, 62, 0, 0, 0, 0], &mut mem), EFAULT);
        assert!(lv2.output().is_empty());
    }

    #[test]
    fn process_exit_registra_codigo() {
        let mut mem = FlatMemory::new(16);
        let mut lv2 = Lv2::new(1);
        assert_eq!(lv2.exit_code(), None);
        lv2.dispatch(SYS_PROCESS_EXIT, [7, 0, 0, 0, 0, 0, 0, 0], &mut mem);
        assert_eq!(lv2.exit_code(), Some(7));
    }

    #[test]
    fn chamada_desconhecida_devolve_enosys() {
        let mut mem = FlatMemory::new(16);
        let mut lv2 = Lv2::new(1);
        assert_eq!(lv2.dispatch(9999, [0; 8], &mut mem), ENOSYS);
    }

    #[test]
    fn tty_write_com_ponteiro_fora_da_memoria_devolve_efault() {
        let mut mem = FlatMemory::new(16);
        let mut lv2 = Lv2::new(1);
        assert_eq!(lv2.dispatch(SYS_TTY_WRITE, [0, 10, 100, 0, 0, 0, 0, 0], &mut mem), EFAULT);
        assert_eq!(lv2.dispatch(SYS_TTY_WRITE, [0, u64::MAX, 2, 0, 0, 0, 0, 0], &mut mem), EFAULT);
        assert!(lv2.output().is_empty());
    }

    #[test]
    fn tty_write_limita_o_tamanho() {
        let mut mem = FlatMemory::new(8192);
        let mut lv2 = Lv2::new(1);
        let n = lv2.dispatch(SYS_TTY_WRITE, [0, 0, 1_000_000, 0, 0, 0, 0, 0], &mut mem);
        assert_eq!(n, TTY_MAX_LEN);
    }
}
