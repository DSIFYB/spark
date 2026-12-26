#include <jni.h>
#include <stddef.h>
#include <stdint.h>
#include "spark_calculator.h"

#define SPARK_INPUT_MAX ((size_t)4096)
#define SPARK_OUTPUT_MAX ((size_t)512)

/* The JVM and Rust only exchange byte arrays: JNI modified UTF-8 is never used.
 * Copy at most 4KiB to local stack, release no pinned JVM memory while Rust works.
 * Rust returns compact UTF-8 JSON, checked against a fixed output bound. */
static jbyteArray bytes_to_java(JNIEnv *env, const uint8_t *bytes, size_t count) {
    if (count == 0 || count > SPARK_OUTPUT_MAX) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, (jsize)count);
    if (result == NULL || (*env)->ExceptionCheck(env)) return NULL;
    (*env)->SetByteArrayRegion(env, result, 0, (jsize)count, (const jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) return NULL;
    return result;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm;
    (void)reserved;
    return JNI_VERSION_1_6;
}

/* Instance method of dev.lumen.chat.NativeCalculator, intentionally not overloaded. */
JNIEXPORT jbyteArray JNICALL
Java_dev_lumen_chat_NativeCalculator_nativeEvaluate(JNIEnv *env, jobject self, jbyteArray input) {
    (void)self;
    uint8_t input_bytes[SPARK_INPUT_MAX];
    uint8_t output_bytes[SPARK_OUTPUT_MAX];
    const uint8_t *source = NULL;
    size_t input_len = 1; /* NULL direct call is a typed invalid_pointer JSON error. */
    if (input != NULL) {
        const jsize length = (*env)->GetArrayLength(env, input);
        if ((*env)->ExceptionCheck(env) || length < 0) return NULL;
        input_len = (size_t)length;
        if (input_len > 0 && input_len <= SPARK_INPUT_MAX) {
            (*env)->GetByteArrayRegion(env, input, 0, length, (jbyte *)input_bytes);
            if ((*env)->ExceptionCheck(env)) return NULL;
            source = input_bytes;
        }
        /* Oversized inputs deliberately retain their length and NULL pointer. Rust checks
         * length BEFORE pointer/read, returning a regular limit error without a Java copy. */
    }
    const size_t count = spark_calc_json_utf8(source, input_len, output_bytes, sizeof output_bytes);
    if (count == 0 || count > sizeof output_bytes) {
        static const uint8_t error[] =
            "{\"ok\":false,\"error\":{\"code\":\"bridge_output_limit\",\"message\":\"Native response exceeded the bridge limit.\",\"byte_offset\":null}}";
        return bytes_to_java(env, error, sizeof error - 1);
    }
    return bytes_to_java(env, output_bytes, count);
}
