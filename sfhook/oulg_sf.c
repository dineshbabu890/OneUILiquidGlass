// SurfaceFlinger hook: loaded first in surfaceflinger's DT_NEEDED list, so its exported
// glShaderSource / eglGetProcAddress interpose RenderEngine's. Every distinct shader source is
// written once, complete, to DUMP (logcat truncates and prunes). Rounded-rect texture programs are
// rewritten by refract.h: rounded-rect vertex shaders pass the corner radius and position on, and
// the matching fragment shaders refract the module's own cards (tagged by a magic corner radius) at
// the rim. A rewrite the driver does not compile is reverted to the original source on the spot.
// debug.oulg.sf.norewrite=1 (read when a shader is first seen) keeps every source unchanged.
#define _GNU_SOURCE
#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <string.h>
#include <unistd.h>
#include <link.h>
#include <sys/mman.h>
#include <sys/system_properties.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include "refract.h"
#include "relocs.h"
#include "main_object.h"
#include "health.h"

#define TAG "OULG_SF"
#define DUMP "/data/misc/surfaceflinger/oulg_shaders.txt"
#define MAX_SEEN 8192

typedef void (*ShaderSourceFn)(GLuint, GLsizei, const GLchar *const *, const GLint *);
typedef __eglMustCastToProperFunctionPointerType (*GetProcFn)(const char *);

static ShaderSourceFn real_shader_source;
typedef void (*CompileFn)(GLuint);
typedef void (*GetShaderivFn)(GLuint, GLenum, GLint *);
static CompileFn real_compile;
static GetShaderivFn real_get_shaderiv;
static GetProcFn real_get_proc;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t seen[MAX_SEEN];
static int seen_count, logged;

void glShaderSource(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths);
__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name);

// The next definition of a symbol. Through DT_NEEDED, RTLD_NEXT finds the GLES/EGL libraries after
// this one; loaded by dlopen its local group holds only libc, liblog and libdl, so the global group
// (surfaceflinger and its own dependencies, which this library is not part of) is searched instead.
static void *resolve(const char *name, void *ours) {
    void *f = dlsym(RTLD_NEXT, name);
    if (!f) f = dlsym(RTLD_DEFAULT, name);
    return f == ours ? NULL : f;
}

// Loaded by dlopen (oulg_inject, route A) this library interposes nothing: its exports are local to
// it. The constructor then points the GOT entries of every loaded object that imports
// glShaderSource or eglGetProcAddress (surfaceflinger's own, where RenderEngine is linked) at this
// library, and keeps the values it replaced as the real functions. Loaded through DT_NEEDED those
// entries already point here and are left alone. RELRO pages are made writable only for the write,
// never executable.
struct got_hook {
    const char *name;
    void *ours;
    void **real;
    int patched;
    int main_patched;
};
static struct got_hook hooks[2];
/** Per-hook entries installed in surfaceflinger's own executable. */
/** Pages whose protection could not be put back after a write (left writable). */
static int prot_failed;

/** PROT_* of the mapping holding addr, from /proc/self/maps, or -1. */
static int page_prot(uintptr_t addr) {
    FILE *f = fopen("/proc/self/maps", "re");
    if (!f) return -1;
    char line[512];
    int prot = -1;
    while (prot < 0 && fgets(line, sizeof line, f)) {
        uintptr_t a, b;
        char perms[5];
        if (sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %4s", &a, &b, perms) != 3 || addr < a || addr >= b) continue;
        prot = (perms[0] == 'r' ? PROT_READ : 0) | (perms[1] == 'w' ? PROT_WRITE : 0) | (perms[2] == 'x' ? PROT_EXEC : 0);
    }
    fclose(f);
    return prot;
}
/**
 * Writes one GOT slot. The page keeps exactly the protection it had: a writable page is written as
 * it is, a read-only one (RELRO) is opened for the write and given its old protection back. An
 * executable page is not touched (it would need execmod), nor one whose protection is unknown.
 */
static int write_slot(void **slot, void *value) {
    if (!slot || (uintptr_t) slot % _Alignof(void *) != 0)
        return 0;

    long page = sysconf(_SC_PAGESIZE);
    if (page <= 0)
        return 0;

    uintptr_t page_size = (uintptr_t) page;
    if ((page_size & (page_size - 1)) != 0 ||
        sizeof(*slot) > page_size)
        return 0;

    uintptr_t addr = (uintptr_t) slot;
    uintptr_t offset = addr & (page_size - 1);

    if (offset > page_size - sizeof(*slot))
        return 0;

    uintptr_t pg = addr - offset;
    if (pg > UINTPTR_MAX - page_size)
        return 0;

    int prot = page_prot(addr);
    if (prot < 0 || (prot & PROT_EXEC))
        return 0;

    if (prot & PROT_WRITE) {
        *slot = value;
        return 1;
    }

    if (mprotect((void *) pg, (size_t) page_size,
                 prot | PROT_WRITE) != 0)
        return 0;

    void *was = *slot;
    *slot = value;

    if (mprotect((void *) pg, (size_t) page_size, prot) != 0) {
        *slot = was;
        prot_failed++;
        __android_log_print(
            ANDROID_LOG_WARN, TAG,
            "GOT page %p left writable: restoring protection failed; entry reverted",
            (void *) pg);
        return 0;
    }

    return 1;
}
/*
 * Check that an address range belongs entirely to one PT_LOAD segment.
 * flags specifies the required ELF segment permissions (for example PF_R).
 */
static int load_range(const struct dl_phdr_info *info,
                      uintptr_t addr, size_t len, ElfW(Word) flags) {
    if (!info || !info->dlpi_phdr || len == 0 || len > UINTPTR_MAX - addr)
        return 0;

    uintptr_t end = addr + (uintptr_t) len;
    uintptr_t base = (uintptr_t) info->dlpi_addr;

    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];

        if (ph->p_type != PT_LOAD || (ph->p_flags & flags) != flags)
            continue;
        if ((uintptr_t) ph->p_vaddr > UINTPTR_MAX - base)
            continue;

        uintptr_t start = base + (uintptr_t) ph->p_vaddr;
        if ((uintptr_t) ph->p_memsz > UINTPTR_MAX - start)
            continue;

        uintptr_t segment_end = start + (uintptr_t) ph->p_memsz;
        if (addr >= start && end <= segment_end)
            return 1;
    }

    return 0;
}
/*
 * Verify that every byte in a range is covered by contiguous readable
 * process mappings. ELF segment permissions alone are not sufficient.
 */
static int mapped_range(uintptr_t addr, size_t len, int required_prot) {
    if (len == 0 || len > UINTPTR_MAX - addr)
        return 0;

    uintptr_t end = addr + (uintptr_t) len;
    uintptr_t cursor = addr;
    FILE *f = fopen("/proc/self/maps", "re");
    if (!f)
        return 0;

    char line[512];
    while (cursor < end && fgets(line, sizeof line, f)) {
        uintptr_t start, stop;
        char perms[5];

        if (sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %4s",
                   &start, &stop, perms) != 3)
            continue;

        if (stop <= cursor)
            continue;
        if (start > cursor)
            break;

        int prot = (perms[0] == 'r' ? PROT_READ : 0) |
                   (perms[1] == 'w' ? PROT_WRITE : 0) |
                   (perms[2] == 'x' ? PROT_EXEC : 0);

        if ((prot & required_prot) != required_prot)
            break;

        cursor = stop < end ? stop : end;
    }

    fclose(f);
    return cursor == end;
}
/*
 * Resolve a dynamic pointer as a link-time ELF virtual address plus
 * the object's load bias. Validate both PT_LOAD bounds and mapped pages.
 */
static int load_address(const struct dl_phdr_info *info, ElfW(Addr) raw,
                        size_t len, ElfW(Word) flags, uintptr_t *out) {
    if (!info || !info->dlpi_phdr || !out || len == 0)
        return 0;

    uintptr_t base = (uintptr_t) info->dlpi_addr;
    if ((uintmax_t) raw > (uintmax_t) (UINTPTR_MAX - base))
        return 0;

    uintptr_t candidate = base + (uintptr_t) raw;
    if (!load_range(info, candidate, len, flags) || !mapped_range(candidate, len, PROT_READ))
        return 0;

    *out = candidate;
    return 1;
}
/*
 * Find the end of the readable PT_LOAD segment containing addr.
 */
static int readable_segment_end(const struct dl_phdr_info *info,
                                uintptr_t addr, uintptr_t *out_end) {
    if (!info || !info->dlpi_phdr || !out_end)
        return 0;

    uintptr_t base = (uintptr_t) info->dlpi_addr;

    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];

        if (ph->p_type != PT_LOAD || !(ph->p_flags & PF_R))
            continue;
        if ((uintptr_t) ph->p_vaddr > UINTPTR_MAX - base)
            continue;

        uintptr_t start = base + (uintptr_t) ph->p_vaddr;
        if ((uintptr_t) ph->p_memsz > UINTPTR_MAX - start)
            continue;

        uintptr_t end = start + (uintptr_t) ph->p_memsz;
        if (addr >= start && addr < end) {
            *out_end = end;
            return 1;
        }
    }

    return 0;
}

/*
 * Validate a GNU hash table and derive its symbol count.
 * Every bucket chain must terminate within the containing readable segment.
 */
static int gnu_hash_symcount(const struct dl_phdr_info *info,
                             ElfW(Addr) raw, ElfW(Addr) strtab_raw, size_t *out_count) {
    if (!info || !out_count)
        return 0;

    uintptr_t hash_addr;
    if (!load_address(info, raw, 4 * sizeof(uint32_t), PF_R, &hash_addr))
        return 0;

    uintptr_t segment_end, strtab_addr;
    if (!readable_segment_end(info, hash_addr, &segment_end) ||
        !load_address(info, strtab_raw, 1, PF_R, &strtab_addr))
        return 0;

    uint32_t header[4];
    memcpy(header, (const void *) hash_addr, sizeof header);

    uint32_t nbuckets = header[0];
    uint32_t symoffset = header[1];
    uint32_t bloom_size = header[2];

    if (nbuckets == 0 || bloom_size == 0)
        return 0;

    if ((size_t) bloom_size > SIZE_MAX / sizeof(ElfW(Addr)) ||
        (size_t) nbuckets > SIZE_MAX / sizeof(uint32_t))
        return 0;

    size_t bloom_bytes = (size_t) bloom_size * sizeof(ElfW(Addr));
    size_t bucket_bytes = (size_t) nbuckets * sizeof(uint32_t);
    size_t prefix = 4 * sizeof(uint32_t);

    if (bloom_bytes > SIZE_MAX - prefix)
        return 0;
    prefix += bloom_bytes;

    if (bucket_bytes > SIZE_MAX - prefix)
        return 0;
    prefix += bucket_bytes;

    if (prefix > segment_end - hash_addr ||
        !load_range(info, hash_addr, prefix, PF_R) ||
        !mapped_range(hash_addr, prefix, PROT_READ))
        return 0;
    uintptr_t buckets_addr = hash_addr + 4 * sizeof(uint32_t) + bloom_bytes;
    uintptr_t chains_addr = buckets_addr + bucket_bytes;
    if (strtab_addr <= chains_addr || strtab_addr > segment_end ||
        !load_range(info, chains_addr, (size_t)(strtab_addr - chains_addr), PF_R) ||
        !mapped_range(chains_addr, (size_t)(strtab_addr - chains_addr), PROT_READ))
        return 0;
    size_t chain_count = (size_t)(strtab_addr - chains_addr) / sizeof(uint32_t);
    if (chain_count == 0)
        return 0;

    uint64_t max_symbol = symoffset; int have_symbol = 0;
    size_t steps = 0;

    for (uint32_t b = 0; b < nbuckets; b++) {
        uint32_t bucket;
        memcpy(&bucket,
               (const void *) (buckets_addr + (uintptr_t) b * sizeof(uint32_t)),
               sizeof bucket);

        if (bucket == 0)
            continue;
        if (bucket < symoffset)
            return 0;

        uint64_t symbol = bucket;

        for (;;) {
            uint64_t index = symbol - symoffset;
            if (index >= chain_count || steps >= chain_count)
                return 0;

            uint32_t chain;
            memcpy(&chain,
                   (const void *) (chains_addr + (uintptr_t) index * sizeof(uint32_t)),
                   sizeof chain);

            steps++;
            if (symbol > max_symbol) {
                max_symbol = symbol;
            }
            have_symbol = 1;

            if (chain & 1)
                break;

            if (symbol == UINT32_MAX)
                return 0;
            symbol++;
        }
    }

    if (!have_symbol) {
        *out_count = (size_t) symoffset;
        return 1;
    }
    if (max_symbol >= SIZE_MAX)
        return 0;
    *out_count = (size_t) max_symbol + 1;
    return 1;
}
struct patch_ctx { struct dl_phdr_info *info; const ElfW(Sym) *symtab; const char *strtab; size_t sym_count; size_t strsz; int is_main; };
static void patch_reloc(uint64_t r_offset, uint64_t r_info, void *arg) {
    struct patch_ctx *c = arg;
    if (!c || !c->info || !c->symtab || !c->strtab)
        return;

    uint32_t type = ELF64_R_TYPE(r_info);
    if (type != R_AARCH64_JUMP_SLOT &&
        type != R_AARCH64_GLOB_DAT &&
        type != R_AARCH64_ABS64)
        return;

    uint32_t sym = ELF64_R_SYM(r_info);
    if (sym == 0 || (size_t) sym >= c->sym_count)
        return;

    ElfW(Word) name_offset = c->symtab[sym].st_name;
    if ((size_t) name_offset >= c->strsz)
        return;

    const char *name = c->strtab + name_offset;
    size_t remaining = c->strsz - (size_t) name_offset;
    if (!memchr(name, '\0', remaining))
        return;

    uintptr_t base = (uintptr_t) c->info->dlpi_addr;
    if ((uintmax_t) r_offset > (uintmax_t) (UINTPTR_MAX - base))
        return;

    uintptr_t slot_addr = base + (uintptr_t) r_offset;
    if (slot_addr % _Alignof(void *) != 0 ||
        !load_range(c->info, slot_addr, sizeof(void *), PF_W) ||
        !mapped_range(slot_addr, sizeof(void *), PROT_READ))
        return;

    void **slot = (void **) slot_addr;

    for (int h = 0; h < 2; h++) {
        if (strcmp(name, hooks[h].name) != 0)
            continue;

        if (*slot == hooks[h].ours) {
            hooks[h].patched++;
            if (c->is_main) hooks[h].main_patched++;
            continue;
        }

        void *was = *slot;
        if (!write_slot(slot, hooks[h].ours)) {
            __android_log_print(
                ANDROID_LOG_WARN, TAG,
                "GOT %s in %s: not writable (protection %d)",
                name,
                c->info->dlpi_name && c->info->dlpi_name[0]
                    ? c->info->dlpi_name : "(main)",
                page_prot(slot_addr));
            continue;
        }

        if (was && !*hooks[h].real)
            *hooks[h].real = was;

        hooks[h].patched++;
        if (c->is_main) hooks[h].main_patched++;

        __android_log_print(
            ANDROID_LOG_INFO, TAG,
            "GOT %s patched in %s (type %u, offset 0x%llx)",
            name,
            c->info->dlpi_name && c->info->dlpi_name[0]
                ? c->info->dlpi_name : "(main)",
            type, (unsigned long long) r_offset);
    }
}
static int patch_object(struct dl_phdr_info *info, size_t size, void *self) {
    (void) size;
    struct oulg_object_walk *object_walk = self;
    int is_main = oulg_object_is_main(object_walk, info && info->dlpi_phdr && info->dlpi_phnum);
    if (!info || !info->dlpi_phdr || !info->dlpi_phnum)
        return 0;
    if (info->dlpi_name && (strstr(info->dlpi_name, "liboulg_sf") || strstr(info->dlpi_name, "/libEGL") || strstr(info->dlpi_name, "/libGLES")))
        return 0;

    const ElfW(Dyn) *dyn = NULL;
    size_t dyn_count = 0;
    uintptr_t base = (uintptr_t) info->dlpi_addr;

    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type != PT_DYNAMIC)
            continue;

        /* Ambiguous or malformed dynamic segments are not safe to traverse. */
        if (dyn || ph->p_memsz == 0 ||
            ph->p_memsz % sizeof(ElfW(Dyn)) != 0 ||
            (uintmax_t) ph->p_memsz > (uintmax_t) SIZE_MAX ||
            (uintmax_t) ph->p_vaddr > (uintmax_t) (UINTPTR_MAX - base))
            return 0;

        uintptr_t dyn_addr = base + (uintptr_t) ph->p_vaddr;
        if (!load_range(info, dyn_addr, (size_t) ph->p_memsz, PF_R) || !mapped_range(dyn_addr, (size_t) ph->p_memsz, PROT_READ))
            return 0;

        dyn = (const ElfW(Dyn) *) dyn_addr;
        dyn_count = (size_t) ph->p_memsz / sizeof(ElfW(Dyn));
    }

    if (!dyn || dyn_count == 0)
        return 0;

    ElfW(Addr) symtab_raw = 0, strtab_raw = 0, gnu_hash_raw = 0;
    ElfW(Addr) jmprel_raw = 0, rela_raw = 0, android_rela_raw = 0;
    ElfW(Xword) strsz_raw = 0, syment = 0, relaent = 0;
    ElfW(Xword) pltrelsz_raw = 0, relasz_raw = 0, packedsz_raw = 0;
    ElfW(Xword) pltrel = 0;
    uint32_t seen = 0;
    int terminated = 0;

    for (size_t i = 0; i < dyn_count; i++) {
        if (dyn[i].d_tag == DT_NULL) {
            terminated = 1;
            break;
        }

        switch (dyn[i].d_tag) {
            case DT_SYMTAB:
                if (seen & (1u << 0)) return 0;
                seen |= 1u << 0; symtab_raw = dyn[i].d_un.d_ptr; break;
            case DT_STRTAB:
                if (seen & (1u << 1)) return 0;
                seen |= 1u << 1; strtab_raw = dyn[i].d_un.d_ptr; break;
            case DT_STRSZ:
                if (seen & (1u << 2)) return 0;
                seen |= 1u << 2; strsz_raw = dyn[i].d_un.d_val; break;
            case DT_SYMENT:
                if (seen & (1u << 3)) return 0;
                seen |= 1u << 3; syment = dyn[i].d_un.d_val; break;
            case DT_GNU_HASH:
                if (seen & (1u << 4)) return 0;
                seen |= 1u << 4; gnu_hash_raw = dyn[i].d_un.d_ptr; break;
            case DT_JMPREL:
                if (seen & (1u << 5)) return 0;
                seen |= 1u << 5; jmprel_raw = dyn[i].d_un.d_ptr; break;
            case DT_PLTRELSZ:
                if (seen & (1u << 6)) return 0;
                seen |= 1u << 6; pltrelsz_raw = dyn[i].d_un.d_val; break;
            case DT_PLTREL:
                if (seen & (1u << 7)) return 0;
                seen |= 1u << 7; pltrel = dyn[i].d_un.d_val; break;
            case DT_RELA:
                if (seen & (1u << 8)) return 0;
                seen |= 1u << 8; rela_raw = dyn[i].d_un.d_ptr; break;
            case DT_RELASZ:
                if (seen & (1u << 9)) return 0;
                seen |= 1u << 9; relasz_raw = dyn[i].d_un.d_val; break;
            case DT_RELAENT:
                if (seen & (1u << 10)) return 0;
                seen |= 1u << 10; relaent = dyn[i].d_un.d_val; break;
            case DT_ANDROID_RELA:
                if (seen & (1u << 11)) return 0;
                seen |= 1u << 11; android_rela_raw = dyn[i].d_un.d_ptr; break;
            case DT_ANDROID_RELASZ:
                if (seen & (1u << 12)) return 0;
                seen |= 1u << 12; packedsz_raw = dyn[i].d_un.d_val; break;
        }
    }

    if (!terminated || (seen & 0x1fu) != 0x1fu)
        return 0;

    if (!!(seen & (1u << 5)) != !!(seen & (1u << 6)) ||
        !!(seen & (1u << 5)) != !!(seen & (1u << 7)) ||
        !!(seen & (1u << 8)) != !!(seen & (1u << 9)) ||
        !!(seen & (1u << 11)) != !!(seen & (1u << 12)))
        return 0;

    if (strsz_raw == 0 || strsz_raw > SIZE_MAX ||
        syment != sizeof(ElfW(Sym)) ||
        ((seen & ((1u << 5) | (1u << 8))) &&
         relaent != sizeof(ElfW(Rela))) ||
        ((seen & (1u << 5)) && pltrel != DT_RELA) ||
        pltrelsz_raw > SIZE_MAX ||
        relasz_raw > SIZE_MAX ||
        packedsz_raw > SIZE_MAX)
        return 0;

    size_t sym_count = 0;
    if (!gnu_hash_symcount(info, gnu_hash_raw, strtab_raw, &sym_count) ||
        sym_count == 0 ||
        sym_count > SIZE_MAX / sizeof(ElfW(Sym)))
        return 0;

    size_t sym_bytes = sym_count * sizeof(ElfW(Sym));
    size_t strsz = (size_t) strsz_raw;
    uintptr_t symtab_addr, strtab_addr;

    if (!load_address(info, symtab_raw, sym_bytes, PF_R, &symtab_addr) ||
        !load_address(info, strtab_raw, strsz, PF_R, &strtab_addr))
        return 0;

    const ElfW(Rela) *jmprel = NULL;
    const ElfW(Rela) *rela = NULL;
    const uint8_t *packed = NULL;
    size_t pltrelsz = (size_t) pltrelsz_raw;
    size_t relasz = (size_t) relasz_raw;
    size_t packedsz = (size_t) packedsz_raw;
    uintptr_t table_addr;

    if ((pltrelsz % sizeof(ElfW(Rela))) != 0 ||
        (relasz % sizeof(ElfW(Rela))) != 0)
        return 0;

    if (pltrelsz != 0) {
        if (!load_address(info, jmprel_raw, pltrelsz, PF_R, &table_addr))
            return 0;
        jmprel = (const ElfW(Rela) *) table_addr;
    }

    if (relasz != 0) {
        if (!load_address(info, rela_raw, relasz, PF_R, &table_addr))
            return 0;
        rela = (const ElfW(Rela) *) table_addr;
    }

    if (packedsz != 0) {
        if (!load_address(info, android_rela_raw, packedsz, PF_R, &table_addr))
            return 0;
        packed = (const uint8_t *) table_addr;
    }

    struct patch_ctx c = {
        info,
        (const ElfW(Sym) *) symtab_addr,
        (const char *) strtab_addr,
        sym_count,
        strsz,
        is_main
    };

    if (oulg_rela_each(jmprel, pltrelsz, patch_reloc, &c) < 0)
        __android_log_print(ANDROID_LOG_WARN, TAG,
                            "GOT DT_JMPREL malformed in %s",
                            info->dlpi_name && info->dlpi_name[0]
                                ? info->dlpi_name : "(main)");

    if (oulg_rela_each(rela, relasz, patch_reloc, &c) < 0)
        __android_log_print(ANDROID_LOG_WARN, TAG,
                            "GOT DT_RELA malformed in %s",
                            info->dlpi_name && info->dlpi_name[0]
                                ? info->dlpi_name : "(main)");

    if (packed && oulg_aps2_each(packed, packedsz, patch_reloc, &c) < 0)
        __android_log_print(ANDROID_LOG_WARN, TAG,
                            "GOT packed relocations of %s unreadable",
                            info->dlpi_name && info->dlpi_name[0]
                                ? info->dlpi_name : "(main)");
    return 0;
}

// A process-bound acknowledgement, independent of residual global properties. Failure to
// write is deliberately unknown to the helper, never evidence of success.
static pthread_mutex_t health_lock = PTHREAD_MUTEX_INITIALIZER;
static int health_got, health_rewrite, health_target;
static void publish_health(int rewrite) {
    if (!health_target) return;
    pthread_mutex_lock(&health_lock);
    health_rewrite |= rewrite;
    char tmp[128]; snprintf(tmp, sizeof tmp, "%s.%d.tmp", OULG_HEALTH, getpid());
    FILE *f = fopen(tmp, "w");
    if (f) {
        fprintf(f, "%d %llu %d %d\n", getpid(), oulg_start(getpid()), health_got, health_rewrite);
        if (fclose(f) == 0) rename(tmp, OULG_HEALTH);
    }
    pthread_mutex_unlock(&health_lock);
}
__attribute__((constructor)) static void loaded(void) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "LOADED pid=%d", getpid());
    hooks[0] = (struct got_hook) { "glShaderSource", (void *) glShaderSource, (void **) &real_shader_source, 0, 0 };
    hooks[1] = (struct got_hook) { "eglGetProcAddress", (void *) eglGetProcAddress, (void **) &real_get_proc, 0, 0 };
    struct oulg_object_walk object_walk = {0};
    dl_iterate_phdr(patch_object, &object_walk);
    // Objects loaded later are not walked. On DZIF the executable itself imports both functions
    // (dzif-port.md), and it is loaded before the entry point; main=0 means that did not hold.
    int main_hooks_ok =
        hooks[0].main_patched > 0 &&
        hooks[1].main_patched > 0;

    __android_log_print(main_hooks_ok && !prot_failed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN,
                        TAG,
                        "GOT_DONE glShaderSource=%d eglGetProcAddress=%d "
                        "main_glShaderSource=%d main_eglGetProcAddress=%d protfail=%d",
                        hooks[0].patched, hooks[1].patched,
                        hooks[0].main_patched, hooks[1].main_patched, prot_failed);
    char exe[256];
    ssize_t exe_len = readlink("/proc/self/exe", exe, sizeof exe - 1);
    if (exe_len > 0) { exe[exe_len] = 0; health_target = !strcmp(exe, "/system/bin/surfaceflinger"); }
    health_got = main_hooks_ok && !prot_failed;
    publish_health(0);
}

static uint64_t fnv1a(const char *s, size_t n) {
    uint64_t h = 1469598103934665603ULL;
    for (size_t i = 0; i < n; i++) { h ^= (unsigned char) s[i]; h *= 1099511628211ULL; }
    return h;
}

static void log_source(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths) {
    size_t total = 0;
    for (GLsizei i = 0; i < count; i++) total += lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
    char *buf = malloc(total + 1);
    if (!buf) return;
    size_t at = 0;
    for (GLsizei i = 0; i < count; i++) {
        size_t n = lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
        memcpy(buf + at, strings[i], n); at += n;
    }
    buf[at] = 0;
    uint64_t h = fnv1a(buf, at);
    pthread_mutex_lock(&lock);
    int fresh = 1;
    for (int i = 0; i < seen_count; i++) if (seen[i] == h) { fresh = 0; break; }
    if (fresh && seen_count < MAX_SEEN) seen[seen_count++] = h;
    int index = fresh ? ++logged : 0;
    pthread_mutex_unlock(&lock);
    if (fresh) {
        char head[160];
        int n = snprintf(head, sizeof head, "\n===== SRC n=%d hash=%016llx shader=%u len=%zu =====\n",
                         index, (unsigned long long) h, shader, at);
        int fd = open(DUMP, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
        if (fd >= 0) {
            write(fd, head, (size_t) n);
            write(fd, buf, at);
            close(fd);
        }
        __android_log_print(ANDROID_LOG_INFO, TAG, "SRC n=%d hash=%016llx len=%zu file=%s",
                            index, (unsigned long long) h, at, fd >= 0 ? "ok" : "failed");
    }
    free(buf);
}

static int rewrite_disabled(void) {
    char v[PROP_VALUE_MAX] = {0};
    return __system_property_get("debug.oulg.sf.norewrite", v) > 0 && v[0] == '1';
}

static void dump_text(const char *tag, GLuint shader, const char *text) {
    int fd = open(DUMP, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    if (fd < 0) return;
    char head[96];
    int n = snprintf(head, sizeof head, "\n===== %s shader=%u =====\n", tag, shader);
    write(fd, head, (size_t) n);
    write(fd, text, strlen(text));
    close(fd);
}

// Compiles text into shader now and reports whether the driver accepted it.
static int compiles(GLuint shader, const char *text) {
    const GLchar *one[1] = {text};
    real_shader_source(shader, 1, one, NULL);
    GLint ok = 0;
    real_compile(shader);
    real_get_shaderiv(shader, GL_COMPILE_STATUS, &ok);
    return ok;
}

// Fragment rewrites read outputs that only rewritten vertex shaders declare. Skia compiles a
// program's fragment shader before its vertex shader, so a vertex shader that cannot carry them
// (neither the full nor the zero-output version compiles) stops further fragment rewrites; the one
// program already paired with it fails to link and Skia retries it unrewritten.
static int vertex_broken;

// Shader diagnostics, read at compile time (requires a SurfaceFlinger restart/cache refresh):
// 1 is the established magenta/cyan tag proof; 2 paints the raw backdrop luminance sampled at the
// KG outline in green, before material, opacity and glow composition; 3 and 4 replace every tagged
// card by its field map (shift, blur radius; refract.h), for host tests. 0 is the production path.
// The lens strength travels in the tag, set live by the module.
static int debug_tint(void) {
    char v[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.oulg.sf.debug", v) <= 0) return 0;
    return v[1] || v[0] < '1' || v[0] > '5' ? 0 : v[0] - '0';
}

static float prop_float(const char *name, float fallback) {
    char v[PROP_VALUE_MAX] = {0};
    if (__system_property_get(name, v) <= 0) return fallback;
    char *end = NULL;
    float f = strtof(v, &end);
    return end != v && *end == '\0' && isfinite(f) ? f : fallback;
}

// Optical profiles, read when a shader is compiled like the debug tint. Profile 0 (heads-up; the
// established material): debug.oulg.sf.core (body blur radius in px, 0 = off), debug.oulg.sf.taps
// (taps per pixel) and debug.oulg.sf.ramp (depth where the body radius is reached, in bevels)
// and debug.oulg.sf.hubloom (bloom control of the body disc; 0 restores the plain disc) and
// debug.oulg.sf.edgeblur (blur radius at the outline in px, one curve to the core; 0 restores v0.7).
// Profile 1 (lockscreen): debug.oulg.sf.kgcore, .kgtaps, .kgramp, .kgsat (body saturation),
// .kgtone (highlight knee), .kgrim (rim reflectance gain), .kgspec (specular strength), .kgflat and
// .kglevel (transmission flattening toward a luma level), .kgcool (cool tint), .kgtilt (rim tilt at
// the outline, rad), .kgline (contour strength) and .kgcorecap (body blur radius cap in px; 80 or
// more restores v0.11) and .kgflatcap (flattening weight cap; 1 restores v0.11) and .kgcoredim (core gain; 0
// restores v0.11) and .kgglow (rim glow width; 1 with kgrim 1 and kgspec 0.30 restores v0.11). Profile 2
// (expanded-shade legibility): debug.oulg.sf.shadecap and .shadelift (luma limits). Profile 3
// (Quick Settings edge light): debug.oulg.sf.qslens (refraction strength; 0 = none), .qsbody (opacity
// of the refracted backdrop at the outline) and .qsdepth (penetration depth in px of light from a
// white edge), the rest OULG_QS_* in refract.h. The edge
// light of profiles 0-2: debug.oulg.sf.hulight, .kglight and .shadelight (gain; 0 restores v0.26
// exactly). KG additionally controls only the faint inward light veil's maximum reach with
// .kgdepth (px), leaving the bright, local backdrop-reactive rim independent. Which
// profile a card gets travels in its tag, set live by the module.
// .kggradient (0..1, default 1) enables the continuous glass/body transition;
// .kggradient=0 with .kgcorecap=62 restores the v0.21 lockscreen reference.
// .kgband (transition width / corner radius, default 0.85; 0 restores v0.22), .kgbodylens (body dome,
// uniform magnification excess, default 0.05) and .kgblurexp (blur curve over the transition, default 2)
// drive the v0.23 continuous refraction/blur field.
static void layered_blur(struct oulg_profile p[OULG_PROFILES]) {
    p[0] = OULG_PROFILES_DEFAULT[0];
    p[0].core = prop_float("debug.oulg.sf.core", OULG_CORE_DEFAULT);
    p[0].taps = (int) prop_float("debug.oulg.sf.taps", OULG_HU_TAPS_DEFAULT);
    p[0].ramp = prop_float("debug.oulg.sf.ramp", OULG_HU_RAMP_DEFAULT);
    p[0].bloom = prop_float("debug.oulg.sf.hubloom", OULG_HU_BLOOM_DEFAULT);
    p[0].edge = prop_float("debug.oulg.sf.edgeblur", OULG_HU_EDGE_DEFAULT);
    p[0].lensbody = prop_float("debug.oulg.sf.hubodylens", OULG_HU_BODYLENS_DEFAULT);
    p[0].blur = prop_float("debug.oulg.sf.hublur", OULG_GLOBAL_BLUR_DEFAULT);
    p[0].refract = prop_float("debug.oulg.sf.hurefract", OULG_GLOBAL_REFRACT_DEFAULT);
    p[0].light = prop_float("debug.oulg.sf.hulight", OULG_HU_LIGHT_DEFAULT);
    // Every field first: those without a property (the edge light's depth, floor and cap) must not be
    // left to the stack.
    p[1] = OULG_PROFILES_DEFAULT[1];
    p[1].core = prop_float("debug.oulg.sf.kgcore", OULG_KG_CORE_DEFAULT);
    p[1].taps = (int) prop_float("debug.oulg.sf.kgtaps", OULG_KG_TAPS_DEFAULT);
    p[1].ramp = prop_float("debug.oulg.sf.kgramp", OULG_KG_RAMP_DEFAULT);
    p[1].sat = prop_float("debug.oulg.sf.kgsat", OULG_KG_SAT_DEFAULT);
    p[1].tone = prop_float("debug.oulg.sf.kgtone", OULG_KG_TONE_DEFAULT);
    p[1].rim = prop_float("debug.oulg.sf.kgrim", OULG_KG_RIM_DEFAULT);
    p[1].spec = prop_float("debug.oulg.sf.kgspec", OULG_KG_SPEC_DEFAULT);
    p[1].flat = prop_float("debug.oulg.sf.kgflat", OULG_KG_FLAT_DEFAULT);
    p[1].level = prop_float("debug.oulg.sf.kglevel", OULG_KG_LEVEL_DEFAULT);
    p[1].cool = prop_float("debug.oulg.sf.kgcool", OULG_KG_COOL_DEFAULT);
    p[1].tilt = prop_float("debug.oulg.sf.kgtilt", OULG_KG_TILT_DEFAULT);
    p[1].line = prop_float("debug.oulg.sf.kgline", OULG_KG_LINE_DEFAULT);
    p[1].ccap = prop_float("debug.oulg.sf.kgcorecap", OULG_KG_CCAP_DEFAULT);
    p[1].fcap = prop_float("debug.oulg.sf.kgflatcap", OULG_KG_FCAP_DEFAULT);
    p[1].cdim = prop_float("debug.oulg.sf.kgcoredim", OULG_KG_CDIM_DEFAULT);
    p[1].glow = prop_float("debug.oulg.sf.kgglow", OULG_KG_GLOW_DEFAULT);
    p[1].gradient = prop_float("debug.oulg.sf.kggradient", OULG_KG_GRADIENT_DEFAULT);
    p[1].band = prop_float("debug.oulg.sf.kgband", OULG_KG_BAND_DEFAULT);
    p[1].lensbody = prop_float("debug.oulg.sf.kgbodylens", OULG_KG_LENSBODY_DEFAULT);
    p[1].blurexp = prop_float("debug.oulg.sf.kgblurexp", OULG_KG_BLUREXP_DEFAULT);
    p[1].edge = prop_float("debug.oulg.sf.kgedgeblur", OULG_KG_EDGE_DEFAULT);
    p[1].blur = prop_float("debug.oulg.sf.kgblur", OULG_GLOBAL_BLUR_DEFAULT);
    p[1].refract = prop_float("debug.oulg.sf.kgrefract", OULG_GLOBAL_REFRACT_DEFAULT);
    p[1].light = prop_float("debug.oulg.sf.kglight", OULG_KG_LIGHT_DEFAULT);
    p[1].lwidth = prop_float("debug.oulg.sf.kgdepth", OULG_KG_LDEPTH_DEFAULT);
    // The Fresnel/contour/specular are also the lens's depth cues. Removing all three on device
    // flattened the keyguard card; preserve them by default, with 0 as an isolated A/B probe.
    oulg_kg_fixed_rim(&p[1], prop_float("debug.oulg.sf.kgfixedrim", 1.0f));
    p[2] = OULG_PROFILES_DEFAULT[2];
    p[2].cap = prop_float("debug.oulg.sf.shadecap", OULG_SHADE_CAP_DEFAULT);
    p[2].lift = prop_float("debug.oulg.sf.shadelift", OULG_SHADE_LIFT_DEFAULT);
    p[2].light = prop_float("debug.oulg.sf.shadelight", OULG_SHADE_LIGHT_DEFAULT);
    p[3] = OULG_PROFILES_DEFAULT[3];
    p[3].lens = prop_float("debug.oulg.sf.qslens", OULG_QS_LENS_DEFAULT);
    p[3].lwidth = prop_float("debug.oulg.sf.qsdepth", OULG_QS_LWIDTH_DEFAULT);
    p[3].body = prop_float("debug.oulg.sf.qsbody", OULG_QS_BODY_DEFAULT);
    p[3].light = prop_float("debug.oulg.sf.qslight", OULG_QS_LIGHT_DEFAULT);
}

// Clear Glass (refract.h), read when a fragment shader is compiled like the profiles above:
// debug.oulg.sf.huclear and .kgclear select it per profile (0 off: the optics-11 GLSL byte for byte;
// 1 every card of the profile; 2 per card, by the tag's strength slice), and the sf.hc* (heads-up) /
// sf.kc* (lockscreen) properties its parameters: band amp body body2 edge core blurexp, plus for the
// lockscreen veil level dim knee sat cool, and for the heads-up fold (meniscus, 0 = slab) sat scrim
// scrimmax neutral (its clear material), adapt and kernel (its adaptive body: 0 the optics-12 discs,
// 1-3 the nested Gaussian, refract.h); fold (meniscus) and lift for both. Every one of them needs a shader recompilation (in
// practice a SurfaceFlinger restart); only the mode-2 tag slice changes live.
// Names are spelled out (no prefix concatenation) so the registry contract test sees each reader.
static void clear_params(struct oulg_clear *c) {
    *c = OULG_CLEAR_DEFAULT;
    c->mode[0] = (int) prop_float("debug.oulg.sf.huclear", 0.0f);
    c->mode[1] = (int) prop_float("debug.oulg.sf.kgclear", 0.0f);
    c->band[0] = prop_float("debug.oulg.sf.hcband", c->band[0]);
    c->amp[0] = prop_float("debug.oulg.sf.hcamp", c->amp[0]);
    c->body[0] = prop_float("debug.oulg.sf.hcbody", c->body[0]);
    c->body2[0] = prop_float("debug.oulg.sf.hcbody2", c->body2[0]);
    c->edge[0] = prop_float("debug.oulg.sf.hcedge", c->edge[0]);
    c->core[0] = prop_float("debug.oulg.sf.hccore", c->core[0]);
    c->blurexp[0] = prop_float("debug.oulg.sf.hcblurexp", c->blurexp[0]);
    c->band[1] = prop_float("debug.oulg.sf.kcband", c->band[1]);
    c->amp[1] = prop_float("debug.oulg.sf.kcamp", c->amp[1]);
    c->body[1] = prop_float("debug.oulg.sf.kcbody", c->body[1]);
    c->body2[1] = prop_float("debug.oulg.sf.kcbody2", c->body2[1]);
    c->edge[1] = prop_float("debug.oulg.sf.kcedge", c->edge[1]);
    c->core[1] = prop_float("debug.oulg.sf.kccore", c->core[1]);
    c->blurexp[1] = prop_float("debug.oulg.sf.kcblurexp", c->blurexp[1]);
    c->veil = prop_float("debug.oulg.sf.kcveil", c->veil);
    c->level = prop_float("debug.oulg.sf.kclevel", c->level);
    c->dim = prop_float("debug.oulg.sf.kcdim", c->dim);
    c->knee = prop_float("debug.oulg.sf.kcknee", c->knee);
    c->sat = prop_float("debug.oulg.sf.kcsat", c->sat);
    c->cool = prop_float("debug.oulg.sf.kccool", c->cool);
    c->fold[0] = prop_float("debug.oulg.sf.hcfold", c->fold[0]);
    c->fold[1] = prop_float("debug.oulg.sf.kcfold", c->fold[1]);
    c->lift[0] = prop_float("debug.oulg.sf.hclift", c->lift[0]);
    c->lift[1] = prop_float("debug.oulg.sf.kclift", c->lift[1]);
    c->neutral = prop_float("debug.oulg.sf.hcneutral", c->neutral);
    c->hlneutral = prop_float("debug.oulg.sf.hchlneutral", c->hlneutral);
    c->hsat = prop_float("debug.oulg.sf.hcsat", c->hsat);
    c->scrim = prop_float("debug.oulg.sf.hcscrim", c->scrim);
    c->scrimmax = prop_float("debug.oulg.sf.hcscrimmax", c->scrimmax);
    c->adapt = prop_float("debug.oulg.sf.hcadapt", c->adapt);
    c->kernel = (int) prop_float("debug.oulg.sf.hckernel", (float) c->kernel);
    oulg_fix_clear(c);
}

// What was last compiled, published once per change: debug.oulg.sf.clear = "hu:<mode>,kg:<mode>"
// and one CLEAR_OPTICS log line with the effective (range-checked) parameters. SELinux may refuse
// surfaceflinger the property write, as for debug.oulg.sf.optics; the log line still records it.
// A mode here is what a fragment program was compiled with, not proof that a card was drawn clear.
static pthread_mutex_t clear_lock = PTHREAD_MUTEX_INITIALIZER;
static struct oulg_clear clear_published;
static int clear_published_any;
static void announce_clear(const struct oulg_clear *c, const struct oulg_profile p[OULG_PROFILES]) {
    pthread_mutex_lock(&clear_lock);
    int changed = !clear_published_any || memcmp(&clear_published, c, sizeof *c) != 0;
    if (changed) { clear_published = *c; clear_published_any = 1; }
    pthread_mutex_unlock(&clear_lock);
    if (!changed) return;
    char state[32];
    snprintf(state, sizeof state, "hu:%d,kg:%d", c->mode[0], c->mode[1]);
    int rc = __system_property_set("debug.oulg.sf.clear", state);
    __android_log_print(ANDROID_LOG_INFO, TAG,
        "CLEAR_OPTICS version=%s hu=%d kg=%d published=%d"
        " hc=band:%.3f,amp:%.4f,body:%.4f,body2:%.4f,edge:%.2f,core:%.2f,blurexp:%.3f,refract:%.3f,blur:%.3f"
        " kc=band:%.3f,amp:%.4f,body:%.4f,body2:%.4f,edge:%.2f,core:%.2f,blurexp:%.3f,refract:%.3f,blur:%.3f"
        " kcmat=veil:%.3f,level:%.3f,dim:%.3f,knee:%.3f,sat:%.3f,cool:%.3f"
        " hcmat=fold:%.3f,cap:%.4f,sat:%.3f,scrim:%.3f,scrimmax:%.3f,adapt:%.3f,lift:%.3f,neutral:%.3f,kernel:%d,hlneutral:%.3f"
        " kcmen=fold:%.3f,cap:%.4f,lift:%.3f",
        OULG_OPTICS_VERSION, c->mode[0], c->mode[1], rc == 0,
        (double) c->band[0], oulg_clear_acap(c, 0, p[0].refract), (double) c->body[0], (double) c->body2[0],
        (double) c->edge[0], (double) c->core[0], (double) c->blurexp[0], (double) p[0].refract, (double) p[0].blur,
        (double) c->band[1], oulg_clear_acap(c, 1, p[1].refract), (double) c->body[1], (double) c->body2[1],
        (double) c->edge[1], (double) c->core[1], (double) c->blurexp[1], (double) p[1].refract, (double) p[1].blur,
        (double) c->veil, (double) c->level, (double) c->dim, (double) c->knee, (double) c->sat, (double) c->cool,
        (double) c->fold[0], oulg_meniscus_cap(c, 0, p[0].refract), (double) c->hsat, (double) c->scrim, (double) c->scrimmax, (double) c->adapt,
        (double) c->lift[0], (double) c->neutral, c->kernel, (double) c->hlneutral, (double) c->fold[1], oulg_meniscus_cap(c, 1, p[1].refract), (double) c->lift[1]);
}

// Tells the module that this library's optics are live (debug.oulg.sf.optics = OULG_OPTICS_VERSION)
// once a fragment rewrite compiles; the module only then lets the compositor light profile-1 cards
// instead of its own edge shader. SELinux may refuse surfaceflinger the write; the boot script and a
// manual setprop are the fallbacks.
static int optics_announced;
static unsigned qs_recognized, qs_compiled;
static void announce_optics(void) {
    if (optics_announced) return;
    optics_announced = 1;
    int rc = __system_property_set("debug.oulg.sf.optics", OULG_OPTICS_VERSION);
    __android_log_print(ANDROID_LOG_INFO, TAG, "OPTICS version=%s announced=%d", OULG_OPTICS_VERSION, rc == 0);
}

void glShaderSource(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths) {
    if (!real_shader_source) real_shader_source = (ShaderSourceFn) resolve("glShaderSource", (void *) glShaderSource);
    if (!real_shader_source) return;
    if (!strings || count <= 0) { real_shader_source(shader, count, strings, lengths); return; }
    log_source(shader, count, strings, lengths);
    if (!real_compile) {
        real_compile = (CompileFn) resolve("glCompileShader", NULL);
        real_get_shaderiv = (GetShaderivFn) resolve("glGetShaderiv", NULL);
    }
    char *joined = NULL;
    if (!rewrite_disabled() && real_compile && real_get_shaderiv) {
        size_t total = 0;
        for (GLsizei i = 0; i < count; i++) total += lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
        joined = malloc(total + 1);
        if (joined) {
            size_t at = 0;
            for (GLsizei i = 0; i < count; i++) {
                size_t n = lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
                memcpy(joined + at, strings[i], n); at += n;
            }
            joined[at] = 0;
        }
    }
    int used = 0;
    if (joined && strstr(joined, "gl_Position")) {
        char *full = oulg_rewrite_vertex(joined, 1);
        if (!full && strstr(joined, "radii_selector") && strstr(joined, "varccoord_S0") && strstr(joined, "vTransformedCoords_")) {
            // A rounded-rect vertex shader this rewrite does not recognise: its fragment shader
            // could expect outputs it lacks.
            vertex_broken = 1;
            __android_log_print(ANDROID_LOG_WARN, TAG, "REWRITE vertex unrecognised; fragment rewrites off");
            dump_text("REWRITE_UNRECOGNISED vertex", shader, joined);
        }
        if (full) {
            int ok = compiles(shader, full);
            __android_log_print(ANDROID_LOG_INFO, TAG, "REWRITE vertex shader=%u compiled=%d", shader, ok);
            dump_text(ok ? "REWRITE_OK vertex" : "REWRITE_FAILED vertex", shader, full);
            free(full);
            used = ok;
            if (!ok) {
                char *zero = oulg_rewrite_vertex(joined, 0);
                used = zero && compiles(shader, zero);
                free(zero);
                if (!used) { vertex_broken = 1; __android_log_print(ANDROID_LOG_WARN, TAG, "REWRITE vertex unusable; fragment rewrites off"); }
            }
        }
    } else if (joined) {
        int dbg = debug_tint();
        struct oulg_profile profiles[OULG_PROFILES];
        layered_blur(profiles);
        struct oulg_clear clear;
        clear_params(&clear);
        char *frag = vertex_broken ? NULL : oulg_rewrite_fragment_cl(joined, dbg, profiles, &clear);
        if (!frag) frag = oulg_rewrite_clip_cl(joined, dbg, profiles, &clear);
        if (frag) {
            int ok = compiles(shader, frag);
            __android_log_print(ANDROID_LOG_INFO, TAG, "REWRITE fragment shader=%u compiled=%d", shader, ok);
            // A second image read (RenderEngine's small-radius crossfade) passes the unblurred
            // backdrop around the lens. Compile time only, at most 8 lines per process.
            int images = oulg_extra_images(joined);
            if (images > 0) {
                static int extra_logged;
                pthread_mutex_lock(&health_lock);
                int log_it = extra_logged < 8; if (log_it) extra_logged++;
                pthread_mutex_unlock(&health_lock);
                if (log_it) __android_log_print(ANDROID_LOG_WARN, TAG,
                    "REWRITE_EXTRA_IMAGE shader=%u compiled=%d images=%d scope=unrewritten-image-read (crossfade below 10 px?)",
                    shader, ok, images);
            }
            // Composition probe (debug 5): the id each program paints in its odd tiles.
            if (dbg == OULG_DEBUG_PROBE)
                __android_log_print(ANDROID_LOG_INFO, TAG, "PROBE shader=%u id=%04x compiled=%d paint=%d texalpha=%d",
                    shader, oulg_probe_id(joined), ok, strstr(joined, "outputColor_S0.w") != NULL,
                    strstr(joined, "vec4(texture(uTextureSampler_0_S1") == NULL);
            dump_text(ok ? "REWRITE_OK fragment" : "REWRITE_FAILED fragment", shader, frag);
            // Shader-source interception proves capability compilation, not runtime uniforms or draws.
            // Profile 3 is selected by a radius tag at draw time, which this hook cannot observe.
            if (strstr(frag, "oulg_edge")) {
                pthread_mutex_lock(&health_lock);
                qs_recognized++; if (ok) qs_compiled++;
                if (qs_recognized <= 8)
                    __android_log_print(ANDROID_LOG_INFO, TAG,
                        "QS_SF_PROFILE3 sfPid=%d start=%llu got=%d rewrite=%d profileTag=3 scope=shader-capability recognized=%u compiled=%u drawn=unmeasured light=%.3f",
                        getpid(), oulg_start(getpid()), health_got, ok, qs_recognized, qs_compiled, (double)profiles[3].light);
                pthread_mutex_unlock(&health_lock);
            }
            free(frag);
            used = ok;
            if (ok) {
                publish_health(1); announce_optics();
                // The profiles as the rewrite range-checked them, for the logged effective amplitude.
                struct oulg_profile fixed[OULG_PROFILES] = {profiles[0], profiles[1], profiles[2], profiles[3]};
                oulg_fix_params(fixed);
                announce_clear(&clear, fixed);
            }
        }
    }
    if (!used) real_shader_source(shader, count, strings, lengths);
    free(joined);
}

// The first names asked of eglGetProcAddress, logged: a renderer that never asks (Vulkan) or that
// asks only for extensions (core GL taken by address) shows here.
static int procs_logged;
__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name) {
    if (procs_logged < 24 && name) { procs_logged++; __android_log_print(ANDROID_LOG_INFO, TAG, "PROC %s", name); }
    if (!real_get_proc) real_get_proc = (GetProcFn) resolve("eglGetProcAddress", (void *) eglGetProcAddress);
    if (name && strcmp(name, "glShaderSource") == 0) return (__eglMustCastToProperFunctionPointerType) glShaderSource;
    return real_get_proc ? real_get_proc(name) : NULL;
}
