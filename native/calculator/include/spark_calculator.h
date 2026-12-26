#ifndef SPARK_CALCULATOR_H
#define SPARK_CALCULATOR_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
/* Exact length of UTF-8 JSON, without NUL. NULL/undersized output => no writes.
 * Supply input_len readable bytes and capacity writable bytes for the call.
 * Input max 4096 bytes; JSON reports validation/overflow errors as data. */
size_t spark_calc_json_utf8(const uint8_t *input, size_t input_len,
                           uint8_t *output, size_t capacity);
#ifdef __cplusplus
}
#endif
#endif
