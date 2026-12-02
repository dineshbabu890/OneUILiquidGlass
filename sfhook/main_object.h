#ifndef OULG_MAIN_OBJECT_H
#define OULG_MAIN_OBJECT_H

#include <stddef.h>

struct oulg_object_walk {
    size_t index;
};

static inline int oulg_object_is_main(
    struct oulg_object_walk *walk,
    int valid_object
) {
    if (!walk)
        return 0;

    int first_object = walk->index == 0;
    walk->index++;

    return first_object && valid_object;
}

#endif
