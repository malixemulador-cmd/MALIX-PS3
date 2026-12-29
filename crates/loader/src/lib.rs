//! Carregador de ELF64 big-endian do PPC64 (EM_PPC64 = 21).
//! Lê os cabeçalhos, copia os segmentos PT_LOAD para a memória e devolve o ponto de entrada.
//! Não decifra arquivos SELF: isso fica fora do escopo deste crate.

use malix_ppu::Memory;

const ELF_MAGIC: [u8; 4] = [0x7f, b'E', b'L', b'F'];
const ELFCLASS64: u8 = 2;
const ELFDATA2MSB: u8 = 2;
const EM_PPC64: u16 = 21;
const PT_LOAD: u32 = 1;

#[derive(Debug, PartialEq, Eq)]
pub enum LoadError {
    TooSmall,
    BadMagic,
    NotElf64BigEndian,
    WrongMachine(u16),
    SegmentOutOfBounds,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Loaded {
    pub entry: u64,
    pub segments: usize,
}

fn be16(b: &[u8], o: usize) -> Result<u16, LoadError> {
    b.get(o..o + 2).map(|s| u16::from_be_bytes([s[0], s[1]])).ok_or(LoadError::TooSmall)
}
fn be32(b: &[u8], o: usize) -> Result<u32, LoadError> {
    b.get(o..o + 4)
        .map(|s| u32::from_be_bytes(s.try_into().unwrap()))
        .ok_or(LoadError::TooSmall)
}
fn be64(b: &[u8], o: usize) -> Result<u64, LoadError> {
    b.get(o..o + 8)
        .map(|s| u64::from_be_bytes(s.try_into().unwrap()))
        .ok_or(LoadError::TooSmall)
}

/// Carrega um ELF64 PPC64 big-endian em `mem`.
pub fn load_elf64(image: &[u8], mem: &mut impl Memory) -> Result<Loaded, LoadError> {
    if image.len() < 64 {
        return Err(LoadError::TooSmall);
    }
    if image[0..4] != ELF_MAGIC {
        return Err(LoadError::BadMagic);
    }
    if image[4] != ELFCLASS64 || image[5] != ELFDATA2MSB {
        return Err(LoadError::NotElf64BigEndian);
    }
    let machine = be16(image, 18)?;
    if machine != EM_PPC64 {
        return Err(LoadError::WrongMachine(machine));
    }

    let entry = be64(image, 24)?;
    let phoff = be64(image, 32)? as usize;
    let phentsize = be16(image, 54)? as usize;
    let phnum = be16(image, 56)? as usize;

    let mut segments = 0;
    for i in 0..phnum {
        let ph = phoff + i * phentsize;
        if be32(image, ph)? != PT_LOAD {
            continue;
        }
        let offset = be64(image, ph + 8)? as usize;
        let vaddr = be64(image, ph + 16)?;
        let filesz = be64(image, ph + 32)? as usize;
        let memsz = be64(image, ph + 40)?;

        // O segmento inteiro (incluindo BSS) precisa caber na memória, senão a escrita
        // estouraria o vetor da RAM.
        let end = vaddr.checked_add(memsz).ok_or(LoadError::SegmentOutOfBounds)?;
        if end > mem.size() || (filesz as u64) > memsz {
            return Err(LoadError::SegmentOutOfBounds);
        }
        let data = image
            .get(offset..offset + filesz)
            .ok_or(LoadError::SegmentOutOfBounds)?;
        for (j, byte) in data.iter().enumerate() {
            mem.write_u8(vaddr + j as u64, *byte);
        }
        // Parte BSS (memsz > filesz) fica zerada, como exige o formato ELF.
        for j in filesz as u64..memsz {
            mem.write_u8(vaddr + j, 0);
        }
        segments += 1;
    }
    Ok(Loaded { entry, segments })
}

#[cfg(test)]
mod tests {
    use super::*;
    use malix_ppu::FlatMemory;

    /// Monta um ELF64 mínimo, big-endian, com um segmento PT_LOAD de `payload`.
    fn build_elf(entry: u64, vaddr: u64, payload: &[u8], memsz: u64) -> Vec<u8> {
        let mut f = vec![0u8; 64 + 56];
        f[0..4].copy_from_slice(&ELF_MAGIC);
        f[4] = ELFCLASS64;
        f[5] = ELFDATA2MSB;
        f[6] = 1; // versão
        f[16..18].copy_from_slice(&2u16.to_be_bytes()); // ET_EXEC
        f[18..20].copy_from_slice(&EM_PPC64.to_be_bytes());
        f[24..32].copy_from_slice(&entry.to_be_bytes());
        f[32..40].copy_from_slice(&64u64.to_be_bytes()); // e_phoff
        f[54..56].copy_from_slice(&56u16.to_be_bytes()); // e_phentsize
        f[56..58].copy_from_slice(&1u16.to_be_bytes()); // e_phnum

        let ph = 64;
        f[ph..ph + 4].copy_from_slice(&PT_LOAD.to_be_bytes());
        let data_off = 120u64;
        f[ph + 8..ph + 16].copy_from_slice(&data_off.to_be_bytes());
        f[ph + 16..ph + 24].copy_from_slice(&vaddr.to_be_bytes());
        f[ph + 32..ph + 40].copy_from_slice(&(payload.len() as u64).to_be_bytes());
        f[ph + 40..ph + 48].copy_from_slice(&memsz.to_be_bytes());
        f.extend_from_slice(payload);
        f
    }

    #[test]
    fn carrega_segmento_e_devolve_entrada() {
        let img = build_elf(0x100, 0x100, &[0x38, 0x60, 0x00, 0x05], 4);
        let mut mem = FlatMemory::new(0x200);
        let loaded = load_elf64(&img, &mut mem).unwrap();
        assert_eq!(loaded, Loaded { entry: 0x100, segments: 1 });
        assert_eq!(mem.read_u32(0x100), 0x3860_0005);
    }

    #[test]
    fn bss_fica_zerado() {
        let img = build_elf(0x100, 0x100, &[0xff, 0xff], 6);
        let mut mem = FlatMemory::new(0x200);
        mem.write_u32(0x102, 0xdead_beef); // lixo prévio
        load_elf64(&img, &mut mem).unwrap();
        assert_eq!(mem.read_u32(0x102) & 0xffff_0000, 0);
    }

    #[test]
    fn rejeita_arquitetura_errada() {
        let mut img = build_elf(0, 0, &[], 0);
        img[18..20].copy_from_slice(&3u16.to_be_bytes()); // x86
        let mut mem = FlatMemory::new(16);
        assert_eq!(load_elf64(&img, &mut mem), Err(LoadError::WrongMachine(3)));
    }

    #[test]
    fn segmento_fora_da_memoria_e_rejeitado_sem_panico() {
        let img = build_elf(0x100, 0x1000, &[1, 2, 3, 4], 4);
        let mut mem = FlatMemory::new(0x200);
        assert_eq!(load_elf64(&img, &mut mem), Err(LoadError::SegmentOutOfBounds));
    }

    #[test]
    fn rejeita_magic_invalido() {
        let mut mem = FlatMemory::new(16);
        assert_eq!(load_elf64(&[0u8; 80], &mut mem), Err(LoadError::BadMagic));
    }
}
