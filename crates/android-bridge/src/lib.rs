//! Interface C estável entre o núcleo em Rust e o app Android.
//!
//! O app Android chama estas funções por JNI (a camada JNI fica do lado Kotlin/Java e
//! ainda não existe). Regras desta interface:
//! - Ponteiros opacos: quem cria a máquina é quem a libera com `malix_machine_free`.
//! - Nenhuma função deixa pânico atravessar a fronteira: pânicos viram `MALIX_PANIC`.
//! - Códigos de retorno são constantes `MALIX_*`, nunca mensagens de texto.

use std::panic::{catch_unwind, AssertUnwindSafe};

use malix_gpu::Gpu;
use malix_loader::{load_elf64, LoadError};
use malix_orchestrator::machine::{Machine, MachineError};

pub const MALIX_OK: i32 = 0;
pub const MALIX_NULL_POINTER: i32 = -1;
pub const MALIX_LOAD_ERROR: i32 = -2;
pub const MALIX_PPU_ERROR: i32 = -3;
pub const MALIX_SPU_ERROR: i32 = -4;
pub const MALIX_GPU_FIFO_ERROR: i32 = -5;
pub const MALIX_PANIC: i32 = -6;
pub const MALIX_BUFFER_TOO_SMALL: i32 = -7;
pub const MALIX_MEMORY_FAULT: i32 = -8;

/// Contadores copiados para o lado Android. Layout fixo (`repr(C)`).
#[repr(C)]
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct MalixStats {
    pub rounds: u64,
    pub ppu_steps: u64,
    pub spu_steps: u64,
    pub spu_stalls: u64,
    pub gpu_commands: u64,
    pub ppu_nanos: u64,
    pub spu_nanos: u64,
    pub gpu_nanos: u64,
    pub frames: u64,
}

fn code_of_machine_error(e: &MachineError) -> i32 {
    match e {
        MachineError::Ppu(_) => MALIX_PPU_ERROR,
        MachineError::Spu(_) => MALIX_SPU_ERROR,
        MachineError::GpuFifo(_) => MALIX_GPU_FIFO_ERROR,
        MachineError::MemoryFault(_) => MALIX_MEMORY_FAULT,
    }
}

fn code_of_load_error(_: &LoadError) -> i32 {
    MALIX_LOAD_ERROR
}

/// Cria uma máquina com RAM de `mem_size` bytes e tela `width` × `height`.
/// Devolve nulo se algo der errado (ponteiro nulo nunca é retornado com sucesso).
///
/// # Safety
/// O ponteiro devolvido deve ser liberado com `malix_machine_free` exatamente uma vez.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_new(width: u32, height: u32, mem_size: u64) -> *mut Machine {
    let result = catch_unwind(|| {
        let gpu = Gpu::new(width as usize, height as usize);
        Box::into_raw(Box::new(Machine::new(0, mem_size as usize, gpu)))
    });
    result.unwrap_or(std::ptr::null_mut())
}

/// Libera uma máquina criada por `malix_machine_new`. Nulo é ignorado.
///
/// # Safety
/// `m` deve vir de `malix_machine_new` e não pode ser usado depois desta chamada.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_free(m: *mut Machine) {
    if !m.is_null() {
        drop(Box::from_raw(m));
    }
}

/// Carrega um ELF64 PPC64 de `len` bytes a partir de `data` e ajusta o PC para o ponto de entrada.
///
/// # Safety
/// `m` deve ser uma máquina válida; `data` deve apontar para `len` bytes legíveis.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_load_elf(m: *mut Machine, data: *const u8, len: usize) -> i32 {
    if m.is_null() || data.is_null() {
        return MALIX_NULL_POINTER;
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let machine = &mut *m;
        let image = std::slice::from_raw_parts(data, len);
        match load_elf64(image, &mut machine.ppu_mem) {
            Ok(loaded) => {
                machine.ppu.pc = loaded.entry;
                MALIX_OK
            }
            Err(e) => code_of_load_error(&e),
        }
    }));
    outcome.unwrap_or(MALIX_PANIC)
}

/// Executa `rounds` rodadas do agendador.
///
/// # Safety
/// `m` deve ser uma máquina válida.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_run(m: *mut Machine, rounds: u64) -> i32 {
    if m.is_null() {
        return MALIX_NULL_POINTER;
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let machine = &mut *m;
        match machine.run(rounds as usize) {
            Ok(()) => MALIX_OK,
            Err(e) => code_of_machine_error(&e),
        }
    }));
    outcome.unwrap_or(MALIX_PANIC)
}

/// Copia os contadores atuais para `out`.
///
/// # Safety
/// `m` deve ser uma máquina válida; `out` deve apontar para um `MalixStats` gravável.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_stats(m: *const Machine, out: *mut MalixStats) -> i32 {
    if m.is_null() || out.is_null() {
        return MALIX_NULL_POINTER;
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let machine = &*m;
        let s = machine.stats();
        *out = MalixStats {
            rounds: s.rounds,
            ppu_steps: s.ppu_steps,
            spu_steps: s.spu_steps,
            spu_stalls: s.spu_stalls,
            gpu_commands: s.gpu_commands,
            ppu_nanos: s.ppu_nanos,
            spu_nanos: s.spu_nanos,
            gpu_nanos: s.gpu_nanos,
            frames: machine.gpu.presented_frames(),
        };
        MALIX_OK
    }));
    outcome.unwrap_or(MALIX_PANIC)
}

/// Atualiza o estado do controle visto pela PPU.
/// `buttons`: bits de botão (ver PadInput.kt). `sticks`: lx<<24 | ly<<16 | rx<<8 | ry.
///
/// # Safety
/// `m` deve ser uma máquina válida e não pode estar em uso por outra thread.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_set_pad(m: *mut Machine, buttons: u32, sticks: u32) -> i32 {
    if m.is_null() {
        return MALIX_NULL_POINTER;
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        (*m).set_pad(buttons, sticks);
        MALIX_OK
    }));
    outcome.unwrap_or(MALIX_PANIC)
}

/// Copia o último quadro apresentado (ARGB 0xAARRGGBB, linha a linha) para `out`.
/// Devolve quantos pixels foram copiados, ou um código negativo `MALIX_*` em caso de erro.
///
/// # Safety
/// `m` deve ser uma máquina válida; `out` deve apontar para `cap` `u32` graváveis.
#[no_mangle]
pub unsafe extern "C" fn malix_machine_frame(m: *const Machine, out: *mut u32, cap: usize) -> i64 {
    if m.is_null() || out.is_null() {
        return MALIX_NULL_POINTER as i64;
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let machine = &*m;
        let pixels = machine.gpu.front();
        if cap < pixels.len() {
            return MALIX_BUFFER_TOO_SMALL as i64;
        }
        std::slice::from_raw_parts_mut(out, pixels.len()).copy_from_slice(pixels);
        pixels.len() as i64
    }));
    outcome.unwrap_or(MALIX_PANIC as i64)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// ELF64 PPC64 big-endian mínimo: um segmento PT_LOAD de três nops, entrada em 0x100.
    fn elf_minimo() -> Vec<u8> {
        let mut f = vec![0u8; 64 + 56 + 12];
        f[0..4].copy_from_slice(&[0x7f, b'E', b'L', b'F']);
        f[4] = 2; // 64 bits
        f[5] = 2; // big-endian
        f[6] = 1;
        f[16..18].copy_from_slice(&2u16.to_be_bytes());
        f[18..20].copy_from_slice(&21u16.to_be_bytes()); // PPC64
        f[24..32].copy_from_slice(&0x100u64.to_be_bytes());
        f[32..40].copy_from_slice(&64u64.to_be_bytes());
        f[54..56].copy_from_slice(&56u16.to_be_bytes());
        f[56..58].copy_from_slice(&1u16.to_be_bytes());
        let ph = 64;
        f[ph..ph + 4].copy_from_slice(&1u32.to_be_bytes()); // PT_LOAD
        f[ph + 8..ph + 16].copy_from_slice(&120u64.to_be_bytes());
        f[ph + 16..ph + 24].copy_from_slice(&0x100u64.to_be_bytes());
        f[ph + 32..ph + 40].copy_from_slice(&12u64.to_be_bytes());
        f[ph + 40..ph + 48].copy_from_slice(&12u64.to_be_bytes());
        // três nops da PPU (ori r0, r0, 0), para as três rodadas do teste
        for i in 0..3 {
            f[120 + 4 * i..124 + 4 * i].copy_from_slice(&0x6000_0000u32.to_be_bytes());
        }
        f
    }

    #[test]
    fn ciclo_completo_pela_interface_c() {
        unsafe {
            let m = malix_machine_new(4, 2, 4096);
            assert!(!m.is_null());
            let img = elf_minimo();
            assert_eq!(malix_machine_load_elf(m, img.as_ptr(), img.len()), MALIX_OK);
            assert_eq!(malix_machine_run(m, 3), MALIX_OK);
            let mut stats = MalixStats::default();
            assert_eq!(malix_machine_stats(m, &mut stats), MALIX_OK);
            assert_eq!(stats.rounds, 3);
            assert_eq!(stats.ppu_steps, 3);
            malix_machine_free(m);
        }
    }

    #[test]
    fn ponteiros_nulos_retornam_codigo_de_erro() {
        unsafe {
            assert_eq!(malix_machine_run(std::ptr::null_mut(), 1), MALIX_NULL_POINTER);
            assert_eq!(
                malix_machine_load_elf(std::ptr::null_mut(), std::ptr::null(), 0),
                MALIX_NULL_POINTER
            );
            let mut stats = MalixStats::default();
            assert_eq!(malix_machine_stats(std::ptr::null(), &mut stats), MALIX_NULL_POINTER);
            malix_machine_free(std::ptr::null_mut()); // não deve falhar
        }
    }

    #[test]
    fn elf_invalido_retorna_erro_de_carga() {
        unsafe {
            let m = malix_machine_new(2, 2, 64);
            let lixo = [0u8; 80];
            assert_eq!(malix_machine_load_elf(m, lixo.as_ptr(), lixo.len()), MALIX_LOAD_ERROR);
            malix_machine_free(m);
        }
    }

    #[test]
    fn frame_copia_o_quadro_e_checa_o_tamanho_do_buffer() {
        unsafe {
            let m = malix_machine_new(4, 2, 64);
            let mut buf = [0u32; 8];
            assert_eq!(malix_machine_frame(m, buf.as_mut_ptr(), 8), 8);
            assert_eq!(buf, [0u32; 8]);
            let mut pequeno = [0u32; 4];
            assert_eq!(
                malix_machine_frame(m, pequeno.as_mut_ptr(), 4),
                MALIX_BUFFER_TOO_SMALL as i64
            );
            assert_eq!(malix_machine_frame(std::ptr::null(), buf.as_mut_ptr(), 8), MALIX_NULL_POINTER as i64);
            malix_machine_free(m);
        }
    }

    #[test]
    fn set_pad_chega_a_ppu() {
        unsafe {
            let m = malix_machine_new(2, 2, 64);
            assert_eq!(malix_machine_set_pad(m, 0x4000, 0x8080_8080), MALIX_OK);
            assert_eq!(malix_machine_set_pad(std::ptr::null_mut(), 0, 0), MALIX_NULL_POINTER);
            malix_machine_free(m);
        }
    }

    #[test]
    fn erro_da_ppu_vira_codigo_sem_panico() {
        unsafe {
            // RAM zerada: a PPU encontra uma instrução inválida na primeira rodada.
            let m = malix_machine_new(2, 2, 64);
            assert_eq!(malix_machine_run(m, 1), MALIX_PPU_ERROR);
            malix_machine_free(m);
        }
    }
}
