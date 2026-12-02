#define _GNU_SOURCE
#include <link.h>
#include <stdio.h>
#include "../main_object.h"

struct test_state {
    struct oulg_object_walk walk;
    size_t calls;
    size_t main_count;
    int failed;
};

static int visit(struct dl_phdr_info *info, size_t size, void *opaque) {
    struct test_state *state = opaque;
    (void) info;
    (void) size;

    int is_main = oulg_object_is_main(&state->walk, info && info->dlpi_phdr && info->dlpi_phnum);
    if (is_main != (state->calls == 0))
        state->failed = 1;
    if (is_main)
        state->main_count++;
    state->calls++;
    return 0;
}

int main(void) {
    struct test_state state = {0};

    if (dl_iterate_phdr(visit, &state) != 0 ||
        state.failed || state.calls == 0 || state.main_count != 1) {
        fprintf(stderr, "FAIL: main executable identification\n");
        return 1;
    }

    puts("main-object: first entry identified exactly once");
    return 0;
}
