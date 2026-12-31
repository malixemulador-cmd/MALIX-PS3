//! Alocador de memória do processo (base para as chamadas de memória do LV2).
//!
//! Gerencia uma região contígua [base, base + tamanho) com alocação alinhada e liberação
//! com fusão de blocos livres vizinhos. Não usa a memória do emulador: só controla os
//! endereços que o programa emulado pode usar. Os números das chamadas que vão expor
//! isso ainda são **a confirmar**.

/// Erro ao alocar ou liberar.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ErroHeap {
    /// Não há bloco livre grande o bastante.
    SemMemoria,
    /// Alinhamento não é potência de dois.
    AlinhamentoInvalido,
    /// Endereço não corresponde a um bloco alocado.
    EnderecoInvalido,
}

/// Região de memória livre/ocupada, em ordem de endereço.
#[derive(Debug)]
pub struct Heap {
    base: u64,
    tamanho: u64,
    /// Blocos alocados: (endereço, tamanho), em ordem crescente de endereço.
    ocupados: Vec<(u64, u64)>,
}

impl Heap {
    pub fn new(base: u64, tamanho: u64) -> Self {
        Self { base, tamanho, ocupados: Vec::new() }
    }

    /// Aloca `tamanho` bytes com endereço múltiplo de `alinhamento` (potência de dois).
    pub fn alocar(&mut self, tamanho: u64, alinhamento: u64) -> Result<u64, ErroHeap> {
        if alinhamento == 0 || !alinhamento.is_power_of_two() {
            return Err(ErroHeap::AlinhamentoInvalido);
        }
        let tamanho = tamanho.max(1);
        let fim_regiao = self.base + self.tamanho;
        // Procura o primeiro intervalo livre que caiba o bloco alinhado (first-fit).
        let mut cursor = self.base;
        for i in 0..=self.ocupados.len() {
            let limite = self.ocupados.get(i).map(|&(a, _)| a).unwrap_or(fim_regiao);
            let inicio = align_up(cursor, alinhamento);
            if let Some(fim) = inicio.checked_add(tamanho) {
                if fim <= limite {
                    self.ocupados.insert(i, (inicio, tamanho));
                    return Ok(inicio);
                }
            }
            if let Some(&(a, t)) = self.ocupados.get(i) {
                cursor = a + t;
            }
        }
        Err(ErroHeap::SemMemoria)
    }

    /// Libera um bloco pelo endereço devolvido por `alocar`.
    pub fn liberar(&mut self, endereco: u64) -> Result<(), ErroHeap> {
        match self.ocupados.binary_search_by_key(&endereco, |&(a, _)| a) {
            Ok(i) => {
                self.ocupados.remove(i);
                Ok(())
            }
            Err(_) => Err(ErroHeap::EnderecoInvalido),
        }
    }

    /// Bytes ocupados no momento.
    pub fn em_uso(&self) -> u64 {
        self.ocupados.iter().map(|&(_, t)| t).sum()
    }
}

fn align_up(valor: u64, alinhamento: u64) -> u64 {
    (valor + alinhamento - 1) & !(alinhamento - 1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aloca_em_ordem_e_respeita_alinhamento() {
        let mut h = Heap::new(0x1000, 0x1000);
        assert_eq!(h.alocar(10, 16), Ok(0x1000));
        assert_eq!(h.alocar(10, 256), Ok(0x1100));
        assert_eq!(h.em_uso(), 20);
    }

    #[test]
    fn alinhamento_que_nao_e_potencia_de_dois_e_recusado() {
        let mut h = Heap::new(0, 4096);
        assert_eq!(h.alocar(8, 3), Err(ErroHeap::AlinhamentoInvalido));
        assert_eq!(h.alocar(8, 0), Err(ErroHeap::AlinhamentoInvalido));
    }

    #[test]
    fn sem_espaco_devolve_erro() {
        let mut h = Heap::new(0, 64);
        assert!(h.alocar(64, 1).is_ok());
        assert_eq!(h.alocar(1, 1), Err(ErroHeap::SemMemoria));
    }

    #[test]
    fn liberar_reaproveita_o_espaco() {
        let mut h = Heap::new(0, 64);
        let a = h.alocar(32, 1).unwrap();
        h.alocar(32, 1).unwrap();
        h.liberar(a).unwrap();
        assert_eq!(h.alocar(32, 1), Ok(a));
    }

    #[test]
    fn liberar_endereco_desconhecido_retorna_erro() {
        let mut h = Heap::new(0, 64);
        h.alocar(8, 1).unwrap();
        assert_eq!(h.liberar(4), Err(ErroHeap::EnderecoInvalido));
        assert_eq!(h.liberar(4), Err(ErroHeap::EnderecoInvalido));
    }

    #[test]
    fn tamanho_zero_ocupa_um_byte() {
        let mut h = Heap::new(0, 4);
        assert_eq!(h.alocar(0, 1), Ok(0));
        assert_eq!(h.em_uso(), 1);
    }
}
