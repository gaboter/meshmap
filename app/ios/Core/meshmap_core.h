// Ядро на Rust, см. core/ffi/src/apple.rs.
#pragma once
#include <stdbool.h>
#include <stdint.h>

// text надо вернуть в meshmap_free. handle заполнен только у meshmap_open.
typedef struct {
    char *text;
    bool failed;
    int64_t handle;
} MeshmapReply;

MeshmapReply meshmap_open(const char *path);
MeshmapReply meshmap_dispatch(int64_t handle, int64_t unix_ms, int64_t steady_ms, const char *event);
MeshmapReply meshmap_restore(int64_t handle, int64_t unix_ms, int64_t steady_ms);
MeshmapReply meshmap_snapshot(int64_t handle, int64_t unix_ms, int64_t steady_ms);
MeshmapReply meshmap_answer(int64_t handle, int64_t unix_ms, int64_t steady_ms, const char *query);
void meshmap_close(int64_t handle);
void meshmap_free(char *text);
