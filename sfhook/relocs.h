// Symbol relocations of one ELF64 object: plain RELA tables (DT_JMPREL, DT_RELA) and Android's
// packed table (DT_ANDROID_RELA, "APS2"). Shared by oulg_sf.c and tools/got_check.c.
#ifndef OULG_RELOCS_H
#define OULG_RELOCS_H

#include <elf.h>
#include <limits.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#ifndef DT_ANDROID_RELA
#define DT_ANDROID_RELA 0x60000011
#endif

#ifndef DT_ANDROID_RELASZ
#define DT_ANDROID_RELASZ 0x60000012
#endif

typedef void (*oulg_reloc_fn)(uint64_t r_offset, uint64_t r_info, void *ctx);

static inline long oulg_rela_each(
    const Elf64_Rela *r, size_t size, oulg_reloc_fn fn, void *ctx) {
    if (size % sizeof *r != 0 ||
        (size != 0 && (!r || !fn)) ||
        size / sizeof *r > (size_t) LONG_MAX)
        return -1;

    size_t count = size / sizeof *r;
    for (size_t k = 0; k < count; k++)
        fn(r[k].r_offset, r[k].r_info, ctx);

    return (long) count;
}

struct oulg_sleb {
    const uint8_t *p;
    const uint8_t *end;
    int bad;
};

/* Decode a signed 64-bit SLEB128 value without signed-shift overflow. */
static inline int oulg_sleb_next(struct oulg_sleb *d, int64_t *out) {
    uint64_t raw = 0;

    for (unsigned i = 0; i < 10; i++) {
        if (d->p >= d->end) {
            d->bad = 1;
            return 0;
        }

        uint8_t byte = *d->p++;
        uint8_t payload = byte & 0x7f;

        /* The tenth byte may contain only the sign-extension encoding. */
        if (i == 9 && ((byte & 0x80) || (payload != 0 && payload != 0x7f))) {
            d->bad = 1;
            return 0;
        }

        if (i < 9)
            raw |= (uint64_t) payload << (i * 7);
        else
            raw |= (uint64_t) (payload & 1) << 63;

        if (!(byte & 0x80)) {
            unsigned shift = (i + 1) * 7;
            if (shift < 64 && (byte & 0x40))
                raw |= UINT64_MAX << shift;

            memcpy(out, &raw, sizeof raw);
            return 1;
        }
    }

    d->bad = 1;
    return 0;
}

static inline int oulg_offset_add(uint64_t *offset, int64_t delta) {
    if (delta >= 0) {
        uint64_t add = (uint64_t) delta;
        if (*offset > UINT64_MAX - add) return 0;
        *offset += add;
    } else {
        uint64_t sub = (uint64_t) (-(delta + 1)) + 1;
        if (*offset < sub) return 0;
        *offset -= sub;
    }
    return 1;
}

/*
 * Parse one APS2 table.
 * A NULL callback performs validation only.
 * The public iterator validates the complete table before invoking callbacks.
 */
static inline long oulg_aps2_pass(
    const uint8_t *table, size_t size, oulg_reloc_fn fn, void *ctx) {
    enum {
        BY_INFO = 1,
        BY_OFFSET_DELTA = 2,
        BY_ADDEND = 4,
        HAS_ADDEND = 8,
        ALL_FLAGS = 15
    };

    if (!table || size < 4 || size > (size_t) PTRDIFF_MAX ||
        table[0] != 'A' || table[1] != 'P' ||
        table[2] != 'S' || table[3] != '2')
        return -1;

    struct oulg_sleb d = { table + 4, table + size, 0 };
    int64_t count, first_offset;

    if (!oulg_sleb_next(&d, &count) ||
        !oulg_sleb_next(&d, &first_offset) ||
        count < 0 ||
        (uint64_t) count > (uint64_t) LONG_MAX)
        return -1;

    uint64_t offset = (uint64_t) first_offset;
    uint64_t info = 0;
    int64_t done = 0;

    while (done < count) {
        int64_t group, flags;
        int64_t delta = 0, addend = 0;

        if (!oulg_sleb_next(&d, &group) ||
            !oulg_sleb_next(&d, &flags) ||
            group <= 0 || group > count - done ||
            flags < 0 || ((uint64_t) flags & ~((uint64_t) ALL_FLAGS)))
            return -1;

        if ((flags & BY_ADDEND) && !(flags & HAS_ADDEND))
            return -1;

        if (flags & BY_OFFSET_DELTA)
            if (!oulg_sleb_next(&d, &delta)) return -1;

        if (flags & BY_INFO) {
            int64_t encoded_info;
            if (!oulg_sleb_next(&d, &encoded_info))
                return -1;
            info = (uint64_t) encoded_info;
        }

        if ((flags & HAS_ADDEND) && (flags & BY_ADDEND))
            if (!oulg_sleb_next(&d, &addend)) return -1;

        for (int64_t i = 0; i < group; i++) {
            if (!(flags & BY_OFFSET_DELTA) &&
                !oulg_sleb_next(&d, &delta))
                return -1;

            if (!oulg_offset_add(&offset, delta))
                return -1;

            if (!(flags & BY_INFO)) {
                int64_t encoded_info;
                if (!oulg_sleb_next(&d, &encoded_info))
                    return -1;
                info = (uint64_t) encoded_info;
            }

            if ((flags & HAS_ADDEND) && !(flags & BY_ADDEND))
                if (!oulg_sleb_next(&d, &addend)) return -1;

            if (fn)
                fn(offset, info, ctx);
        }

        done += group;
    }

    /* DT_ANDROID_RELASZ describes the complete packed table. */
    if (d.bad || d.p != d.end)
        return -1;

    return (long) count;
}

static inline long oulg_aps2_each(
    const uint8_t *table, size_t size, oulg_reloc_fn fn, void *ctx) {
    /* First pass: validate everything without side effects. */
    long count = oulg_aps2_pass(table, size, NULL, NULL);
    if (count < 0 || !fn) return count;

    /* Second pass: the validated table is now safe to enumerate. */
    return oulg_aps2_pass(table, size, fn, ctx);
}

#endif
