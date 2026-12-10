#pragma once
#include <cstdint>
#include <cstddef>
typedef int32_t jint;
typedef int64_t jlong;
typedef unsigned char jboolean;
typedef float jfloat;
typedef double jdouble;
typedef int32_t jsize;
typedef signed char jbyte;
struct _jobject;
typedef _jobject* jobject;
typedef _jobject* jstring;
typedef _jobject* jbyteArray;
typedef _jobject* jfloatArray;
typedef _jobject* jarray;
typedef _jobject* jclass;
#define JNIEXPORT
#define JNICALL
#define JNI_TRUE 1
#define JNI_FALSE 0
struct JNIEnv {
    const char* GetStringUTFChars(jstring, jboolean*);
    void ReleaseStringUTFChars(jstring, const char*);
    jsize GetArrayLength(jarray);
    void GetFloatArrayRegion(jfloatArray, jsize, jsize, jfloat*);
    jbyteArray NewByteArray(jsize);
    jfloatArray NewFloatArray(jsize);
    void SetFloatArrayRegion(jfloatArray, jsize, jsize, const jfloat*);
    void GetByteArrayRegion(jbyteArray, jsize, jsize, jbyte*);
    void SetByteArrayRegion(jbyteArray, jsize, jsize, const signed char*);
};
