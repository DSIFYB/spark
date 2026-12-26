/*
 * Spark QuickJS worker JNI. The JS runtime gets no host bindings except a
 * bounded console. quickjs-libc, its os/std modules, and bytecode load are
 * intentionally not compiled/used. Android calls this in an isolated service.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "quickjs.h"

#define MAX_SOURCE (24 * 1024)
#define MAX_OUTPUT 8192
#define HEAP_BYTES (8 * 1024 * 1024)
#define STACK_BYTES (512 * 1024)
#define DEADLINE_MS 650
#define MAX_JOBS 1024
#define MAX_REJECTIONS 16

typedef struct {
    uint8_t bytes[MAX_OUTPUT];
    size_t length;
} SparkOutput;
typedef struct {
    SparkOutput out, err;
    int64_t deadline;
    int truncated, timeout, rejection_overflow;
    size_t rejections;
    JSValue promises[MAX_REJECTIONS];
} SparkRun;

static int64_t mono_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return -1;
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}
static int past_deadline(SparkRun *run) {
    const int64_t now = mono_ms();
    if (now < 0 || now >= run->deadline) run->timeout = 1;
    return run->timeout;
}
static int interrupt_run(JSRuntime *runtime, void *opaque) {
    (void)runtime;
    return past_deadline(opaque);
}
/* Copy complete UTF-8 code points when ending at a budget boundary. QuickJS
 * emits UTF-8, and a dangling codepoint must not corrupt a subsequent line. */
static void append(SparkRun *run, SparkOutput *dest, const char *data, size_t count) {
    const size_t remaining = MAX_OUTPUT - run->out.length - run->err.length;
    size_t n = count <= remaining ? count : remaining;
    if (n < count) {
        while (n && (((unsigned char)data[n]) & 0xC0) == 0x80) n--;
        run->truncated = 1;
    }
    for (size_t i = 0; i < n; i++) {
        const unsigned char c = (unsigned char)data[i];
        dest->bytes[dest->length++] = c < 0x20 && c != '\n' && c != '\t' ? '?' : c;
    }
}
static JSValue append_console(JSContext *ctx, int argc, JSValueConst *argv, int use_err) {
    SparkRun *run = JS_GetContextOpaque(ctx);
    SparkOutput *dest = use_err ? &run->err : &run->out;
    for (int i = 0; i < argc; i++) {
        if (past_deadline(run)) return JS_ThrowInternalError(ctx, "interrupted");
        if (run->out.length + run->err.length == MAX_OUTPUT) {
            run->truncated = 1;
            return JS_UNDEFINED;
        }
        if (i) append(run, dest, " ", 1);
        size_t len;
        const char *data = JS_ToCStringLen(ctx, &len, argv[i]);
        if (!data) return JS_EXCEPTION;
        append(run, dest, data, len);
        JS_FreeCString(ctx, data);
    }
    append(run, dest, "\n", 1);
    return JS_UNDEFINED;
}
static JSValue out_console(JSContext *ctx, JSValueConst self, int argc, JSValueConst *argv) {
    (void)self;
    return append_console(ctx, argc, argv, 0);
}
static JSValue err_console(JSContext *ctx, JSValueConst self, int argc, JSValueConst *argv) {
    (void)self;
    return append_console(ctx, argc, argv, 1);
}
/* Explicitly deny both static and dynamic module loaders. No input is treated
 * as a filename, host capability, URL, or precompiled bytecode. */
static JSModuleDef *deny_module(JSContext *ctx, const char *module, void *opaque) {
    (void)module;
    (void)opaque;
    JS_ThrowTypeError(ctx, "module loading is disabled");
    return NULL;
}
static void rejection(JSContext *ctx, JSValueConst promise, JSValueConst reason,
                      JS_BOOL handled, void *opaque) {
    (void)reason;
    SparkRun *run = opaque;
    if (handled) {
        for (size_t i = 0; i < run->rejections; i++) {
            if (JS_VALUE_GET_PTR(run->promises[i]) == JS_VALUE_GET_PTR(promise)) {
                JS_FreeValue(ctx, run->promises[i]);
                run->promises[i] = run->promises[--run->rejections];
                return;
            }
        }
        return;
    }
    if (run->rejections == MAX_REJECTIONS) {
        run->rejection_overflow = 1;
        return;
    }
    run->promises[run->rejections++] = JS_DupValue(ctx, promise);
}
static void append_exception(SparkRun *run, JSContext *ctx) {
    JSValue err = JS_GetException(ctx);
    if (!past_deadline(run)) {
        JSValue detail;
        /* Don't run arbitrary object.toString() as part of error formatting. */
        if (JS_IsError(ctx, err)) detail = JS_GetPropertyStr(ctx, err, "message");
        else detail = JS_DupValue(ctx, err);
        if (!past_deadline(run)) {
            if (JS_IsString(detail)) {
                size_t len;
                const char *p = JS_ToCStringLen(ctx, &len, detail);
                if (p) {
                    append(run, &run->err, p, len);
                    JS_FreeCString(ctx, p);
                } else append(run, &run->err, "JavaScript error", 16);
            } else append(run, &run->err, "JavaScript error", 16);
            append(run, &run->err, "\n", 1);
        }
        JS_FreeValue(ctx, detail);
    }
    JS_FreeValue(ctx, err);
}
/* Makes potentially blocking Atomics.wait unavailable to any evaluation; no
 * SharedArrayBuffer capability is handed out in any other binding. */
static int setup_context(JSContext *ctx) {
    JSValue global = JS_GetGlobalObject(ctx);
    JSValue console = JS_NewObject(ctx);
    int ok = 0;
    if (!JS_IsException(console) &&
        JS_SetPropertyStr(ctx, console, "log", JS_NewCFunction(ctx, out_console, "log", 1)) >= 0 &&
        JS_SetPropertyStr(ctx, console, "error", JS_NewCFunction(ctx, err_console, "error", 1)) >= 0 &&
        JS_SetPropertyStr(ctx, global, "SharedArrayBuffer", JS_UNDEFINED) >= 0 &&
        JS_SetPropertyStr(ctx, global, "Atomics", JS_UNDEFINED) >= 0) {
        ok = JS_SetPropertyStr(ctx, global, "console", JS_DupValue(ctx, console)) >= 0;
    }
    JS_FreeValue(ctx, console);
    JS_FreeValue(ctx, global);
    return ok;
}
static int evaluate(SparkRun *run, const char *script, size_t size) {
    JSRuntime *rt = JS_NewRuntime();
    if (!rt) return 125;
    JS_SetMemoryLimit(rt, HEAP_BYTES);
    JS_SetMaxStackSize(rt, STACK_BYTES);
    JS_SetInterruptHandler(rt, interrupt_run, run);
    JS_SetModuleLoaderFunc(rt, NULL, deny_module, NULL);
    JS_SetHostPromiseRejectionTracker(rt, rejection, run);
    JSContext *ctx = JS_NewContext(rt);
    if (!ctx) { JS_FreeRuntime(rt); return 125; }
    JS_SetContextOpaque(ctx, run);

    int code = 0;
    if (!setup_context(ctx)) {
        code = 125;
    } else {
        JSValue value = JS_Eval(ctx, script, size, "work.js", JS_EVAL_TYPE_GLOBAL);
        if (JS_IsException(value)) {
            append_exception(run, ctx);
            code = 1;
        }
        JS_FreeValue(ctx, value);
        int jobs = 0;
        while (code == 0 && JS_IsJobPending(rt) && !past_deadline(run)) {
            if (jobs++ == MAX_JOBS) {
                append(run, &run->err, "Microtask limit exceeded.\n", 26);
                code = 124;
                break;
            }
            JSContext *job_ctx = NULL;
            if (JS_ExecutePendingJob(rt, &job_ctx) < 0) {
                if (job_ctx) append_exception(run, job_ctx);
                code = 1;
            }
        }
        if (code == 0 && (run->rejections || run->rejection_overflow)) {
            append(run, &run->err, "Unhandled JavaScript promise rejection.\n", 40);
            code = 1;
        }
    }
    JS_SetHostPromiseRejectionTracker(rt, NULL, NULL);
    for (size_t i = 0; i < run->rejections; i++) JS_FreeValue(ctx, run->promises[i]);
    JS_FreeContext(ctx);
    JS_FreeRuntime(rt);
    if (past_deadline(run)) {
        static const char message[] = "JavaScript time limit exceeded.\n";
        append(run, &run->err, message, sizeof(message) - 1);
        return 124;
    }
    if (code == 125) {
        static const char message[] = "Could not initialize JavaScript sandbox.\n";
        append(run, &run->err, message, sizeof(message) - 1);
    }
    return code;
}
static int set_bytes(JNIEnv *env, jobjectArray target, jsize at, const uint8_t *bytes, jsize n) {
    jbyteArray item = (*env)->NewByteArray(env, n);
    if (!item) return 0;
    if (n) (*env)->SetByteArrayRegion(env, item, 0, n, (const jbyte *)bytes);
    if (!(*env)->ExceptionCheck(env)) (*env)->SetObjectArrayElement(env, target, at, item);
    (*env)->DeleteLocalRef(env, item);
    return !(*env)->ExceptionCheck(env);
}
JNIEXPORT jobjectArray JNICALL Java_dev_lumen_chat_NativeQuickJs_evalRaw(
    JNIEnv *env, jclass type, jbyteArray source
) {
    (void)type;
    if (!source) return NULL;
    const jsize size = (*env)->GetArrayLength(env, source);
    if (size < 0 || size > MAX_SOURCE) return NULL;
    char *script = malloc((size_t)size + 1);
    if (!script) return NULL;
    if (size) (*env)->GetByteArrayRegion(env, source, 0, size, (jbyte *)script);
    if ((*env)->ExceptionCheck(env)) { free(script); return NULL; }
    script[size] = '\0';

    SparkRun run = {0};
    const int64_t now = mono_ms();
    run.deadline = now < 0 ? 0 : now + DEADLINE_MS;
    const uint8_t code = now < 0 ? 125 : (uint8_t)evaluate(&run, script, (size_t)size);
    free(script);
    const uint8_t metadata[] = {code, (uint8_t)run.truncated};
    jclass bytes_class = (*env)->FindClass(env, "[B");
    if (!bytes_class) return NULL;
    jobjectArray result = (*env)->NewObjectArray(env, 3, bytes_class, NULL);
    (*env)->DeleteLocalRef(env, bytes_class);
    if (!result || !set_bytes(env, result, 0, metadata, 2) ||
        !set_bytes(env, result, 1, run.out.bytes, (jsize)run.out.length) ||
        !set_bytes(env, result, 2, run.err.bytes, (jsize)run.err.length)) return NULL;
    return result;
}
