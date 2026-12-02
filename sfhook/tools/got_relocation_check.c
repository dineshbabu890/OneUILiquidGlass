#include <stdio.h>
#include "../relocs.h"

struct result {
    unsigned count;
    int shader_source;
    int get_proc;
};

static void inspect(uint64_t offset, uint64_t info, void *opaque) {
    struct result *r = opaque;
    uint32_t type = ELF64_R_TYPE(info);
    uint32_t symbol = ELF64_R_SYM(info);

    if (offset == UINT64_C(0x928270) &&
        type == R_AARCH64_GLOB_DAT && symbol == 0x4c7)
        r->shader_source++;

    if (offset == UINT64_C(0x92a328) &&
        type == R_AARCH64_JUMP_SLOT && symbol == 0x4ee)
        r->get_proc++;

    r->count++;
}

int main(void) {
    const Elf64_Rela entries[] = {
        {
            .r_offset = UINT64_C(0x928270),
            .r_info = ELF64_R_INFO(0x4c7, R_AARCH64_GLOB_DAT),
            .r_addend = 0
        },
        {
            .r_offset = UINT64_C(0x92a328),
            .r_info = ELF64_R_INFO(0x4ee, R_AARCH64_JUMP_SLOT),
            .r_addend = 0
        }
    };

    struct result result = {0};
    long count = oulg_rela_each(entries, sizeof entries, inspect, &result);

    if (count != 2 || result.count != 2 ||
        result.shader_source != 1 || result.get_proc != 1) {
        fprintf(stderr, "FAIL: target relocation fixture\n");
        return 1;
    }

    puts("got-relocations: both target relocation types recognized");
    return 0;
}
