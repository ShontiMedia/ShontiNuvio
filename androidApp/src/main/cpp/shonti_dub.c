// A minimal JNI bridge to the ONNX Runtime library that sherpa-onnx ships. ONNX Runtime's own Java package can't be
// used: its JNI part only loads next to a runtime of exactly its own version. The runtime is found by name instead.
#include <dlfcn.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "onnxruntime_c_api.h"

#define MAX_TENSORS 12

static const OrtApi *ort;
static OrtEnv *env_;
static OrtMemoryInfo *memory;

static void throwText(JNIEnv *env, const char *text) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type) (*env)->ThrowNew(env, type, text);
}

/** Returns 1 and throws when [status] is an error. */
static int failed(JNIEnv *env, OrtStatus *status) {
    if (!status) return 0;
    throwText(env, ort->GetErrorMessage(status));
    ort->ReleaseStatus(status);
    return 1;
}

// Called once from the Kotlin object's initializer.
JNIEXPORT void JNICALL Java_com_nuvio_app_shonti_dub_ShontiDubOrt_init(JNIEnv *env, jobject self) {
    if (ort) return;
    void *library = dlopen("libonnxruntime.so", RTLD_NOW);
    const OrtApiBase *(*base)(void) = library ? (const OrtApiBase *(*)(void)) dlsym(library, "OrtGetApiBase") : NULL;
    const OrtApi *api = base ? base()->GetApi(ORT_API_VERSION) : NULL;
    if (!api) {
        throwText(env, "ONNX Runtime is not available");
        return;
    }
    ort = api;
    if (failed(env, ort->CreateEnv(ORT_LOGGING_LEVEL_ERROR, "shonti-dub", &env_)) ||
        failed(env, ort->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &memory))) {
        ort = NULL;
    }
}

JNIEXPORT jlong JNICALL Java_com_nuvio_app_shonti_dub_ShontiDubOrt_open(JNIEnv *env, jobject self, jstring path,
                                                                       jint threads) {
    OrtSessionOptions *options = NULL;
    OrtSession *session = NULL;
    if (failed(env, ort->CreateSessionOptions(&options))) return 0;
    const char *file = (*env)->GetStringUTFChars(env, path, NULL);
    // Idle threads sleep instead of spinning: a film is playing on the same processor.
    if (file && !failed(env, ort->SetIntraOpNumThreads(options, threads)) &&
        !failed(env, ort->SetInterOpNumThreads(options, 1)) &&
        !failed(env, ort->AddSessionConfigEntry(options, "session.intra_op.allow_spinning", "0"))) {
        failed(env, ort->CreateSession(env_, file, options, &session));
    }
    if (file) (*env)->ReleaseStringUTFChars(env, path, file);
    ort->ReleaseSessionOptions(options);
    return (jlong) (intptr_t) session;
}

JNIEXPORT void JNICALL Java_com_nuvio_app_shonti_dub_ShontiDubOrt_close(JNIEnv *env, jobject self, jlong handle) {
    if (handle) ort->ReleaseSession((OrtSession *) (intptr_t) handle);
}

JNIEXPORT jbyteArray JNICALL Java_com_nuvio_app_shonti_dub_ShontiDubOrt_metadata(JNIEnv *env, jobject self,
                                                                                jlong handle, jstring key) {
    OrtModelMetadata *metadata = NULL;
    OrtAllocator *allocator = NULL;
    char *value = NULL;
    jbyteArray result = NULL;
    if (failed(env, ort->GetAllocatorWithDefaultOptions(&allocator)) ||
        failed(env, ort->SessionGetModelMetadata((OrtSession *) (intptr_t) handle, &metadata))) return NULL;
    const char *name = (*env)->GetStringUTFChars(env, key, NULL);
    if (name && !failed(env, ort->ModelMetadataLookupCustomMetadataMap(metadata, allocator, name, &value)) && value) {
        jsize size = (jsize) strlen(value);
        result = (*env)->NewByteArray(env, size);
        if (result) (*env)->SetByteArrayRegion(env, result, 0, size, (const jbyte *) value);
    }
    if (value) allocator->Free(allocator, value);
    if (name) (*env)->ReleaseStringUTFChars(env, key, name);
    ort->ReleaseModelMetadata(metadata);
    return result;
}

/** [inputs] holds long[] or float[] arrays, [shapes] their long[] shapes. Every output is a float tensor. */
JNIEXPORT jobjectArray JNICALL Java_com_nuvio_app_shonti_dub_ShontiDubOrt_run(
        JNIEnv *env, jobject self, jlong handle, jobjectArray inputNames, jobjectArray inputs, jobjectArray shapes,
        jobjectArray outputNames) {
    const jsize count = (*env)->GetArrayLength(env, inputNames);
    const jsize outputCount = (*env)->GetArrayLength(env, outputNames);
    if (count > MAX_TENSORS || outputCount > MAX_TENSORS) {
        throwText(env, "Too many tensors");
        return NULL;
    }
    jstring nameRefs[MAX_TENSORS] = {0}, outputRefs[MAX_TENSORS] = {0};
    const char *names[MAX_TENSORS] = {0}, *outputs[MAX_TENSORS] = {0};
    void *data[MAX_TENSORS] = {0};
    OrtValue *values[MAX_TENSORS] = {0}, *results[MAX_TENSORS] = {0};
    jobjectArray answer = NULL;
    jclass longs = (*env)->FindClass(env, "[J");
    jclass floats = (*env)->FindClass(env, "[F");
    int ok = longs && floats;

    for (jsize i = 0; ok && i < count; i++) {
        nameRefs[i] = (jstring) (*env)->GetObjectArrayElement(env, inputNames, i);
        names[i] = (*env)->GetStringUTFChars(env, nameRefs[i], NULL);
        jarray input = (jarray) (*env)->GetObjectArrayElement(env, inputs, i);
        jlongArray shape = (jlongArray) (*env)->GetObjectArrayElement(env, shapes, i);
        jlong dims[8];
        const jsize rank = (*env)->GetArrayLength(env, shape);
        const jsize length = (*env)->GetArrayLength(env, input);
        const int isLong = (*env)->IsInstanceOf(env, input, longs);
        const size_t bytes = (size_t) length * (isLong ? sizeof(jlong) : sizeof(jfloat));
        ok = names[i] && rank <= 8 && (data[i] = malloc(bytes ? bytes : 1)) != NULL;
        if (ok) {
            (*env)->GetLongArrayRegion(env, shape, 0, rank, dims);
            if (isLong) (*env)->GetLongArrayRegion(env, (jlongArray) input, 0, length, (jlong *) data[i]);
            else (*env)->GetFloatArrayRegion(env, (jfloatArray) input, 0, length, (jfloat *) data[i]);
            ok = !failed(env, ort->CreateTensorWithDataAsOrtValue(
                    memory, data[i], bytes, (const int64_t *) dims, (size_t) rank,
                    isLong ? ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64 : ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &values[i]));
        }
        (*env)->DeleteLocalRef(env, input);
        (*env)->DeleteLocalRef(env, shape);
    }
    for (jsize i = 0; ok && i < outputCount; i++) {
        outputRefs[i] = (jstring) (*env)->GetObjectArrayElement(env, outputNames, i);
        outputs[i] = (*env)->GetStringUTFChars(env, outputRefs[i], NULL);
        ok = outputs[i] != NULL;
    }

    if (ok && !failed(env, ort->Run((OrtSession *) (intptr_t) handle, NULL, names, (const OrtValue *const *) values,
                                    (size_t) count, outputs, (size_t) outputCount, results))) {
        answer = (*env)->NewObjectArray(env, outputCount, floats, NULL);
        for (jsize i = 0; answer && i < outputCount; i++) {
            OrtTensorTypeAndShapeInfo *info = NULL;
            size_t size = 0;
            float *raw = NULL;
            if (failed(env, ort->GetTensorTypeAndShape(results[i], &info))) break;
            int bad = failed(env, ort->GetTensorShapeElementCount(info, &size));
            ort->ReleaseTensorTypeAndShapeInfo(info);
            if (bad || failed(env, ort->GetTensorMutableData(results[i], (void **) &raw))) break;
            jfloatArray array = (*env)->NewFloatArray(env, (jsize) size);
            if (!array) break;
            (*env)->SetFloatArrayRegion(env, array, 0, (jsize) size, raw);
            (*env)->SetObjectArrayElement(env, answer, i, array);
            (*env)->DeleteLocalRef(env, array);
        }
    } else if (!ok) {
        throwText(env, "Could not prepare the model input");
    }

    for (jsize i = 0; i < count; i++) {
        if (values[i]) ort->ReleaseValue(values[i]);
        free(data[i]);
        if (names[i]) (*env)->ReleaseStringUTFChars(env, nameRefs[i], names[i]);
    }
    for (jsize i = 0; i < outputCount; i++) {
        if (results[i]) ort->ReleaseValue(results[i]);
        if (outputs[i]) (*env)->ReleaseStringUTFChars(env, outputRefs[i], outputs[i]);
    }
    return answer;
}
