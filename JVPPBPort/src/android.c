// JVPPBPort: calls into the Android app's Java side
// (JVPPBPort/android/java/com/jvppbport/JVPPBActivity.java). Empty on other
// systems.
#ifndef __ANDROID__
#include "jvppbport.h"

void PortAndroidVibrate(int on)
{
    (void)on;
}

int PortAndroidPadVibrate(int on)
{
    (void)on;
    return 0;
}

void PortAndroidFinish(void)
{
}
#else
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <jni.h>
#include <SDL3/SDL.h>
#include "jvppbport.h"
#include "constants/global.h"
#include <stdatomic.h>

// Set before SDL starts the game thread. The compositor must never read game
// state directly. Publish only one small value from the finished frame.
static int sDuo;
static atomic_int sFrameLayout = -544;

JNIEXPORT void JNICALL Java_com_jvppbport_JVPPBActivity_setDuoMode(JNIEnv *env, jclass cls, jboolean enabled)
{
    (void)env;
    (void)cls;
    sDuo = enabled;
    atomic_store(&sFrameLayout, -544);
}

int PortAndroidDuo(void)
{
    return sDuo;
}

void PortAndroidFrame(int state, int x, int y, int w, int h)
{
    int layout = -544;
    if (w == PORT_CANVAS_WIDTH && h == PORT_CANVAS_HEIGHT && x == 0)
        layout = y;  // A table stays split during travel, pause, scoring and dialog overlays.
    else if (w == PORT_CANVAS_WIDTH && h == 544)
    {
        switch (state)
        {
        case STATE_INTRO: layout = -160; break;
        case STATE_TITLE: layout = -1272; break;
        case STATE_SCORES_MAIN:
        case STATE_SCORES_IDLE: layout = -1288; break;
        case STATE_FIELD_SELECT: layout = -2000; break;
        }
    }
    atomic_store(&sFrameLayout, layout);
}

JNIEXPORT jint JNICALL Java_org_libsdl_app_Duo_canvasTop(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    return atomic_load(&sFrameLayout);
}

// The name the Java side gives its copy of the picked file (in the app's cache folder).
#define PICKED_NAME "/jvppbport-rom.gba"

// Calls a static method of the app's activity that takes nothing, or one
// boolean (arg >= 0), and returns nothing.
static void CallActivity(const char *method, int arg)
{
    JNIEnv *env = SDL_GetAndroidJNIEnv();
    jobject activity = SDL_GetAndroidActivity();
    jclass cls;
    jmethodID id;

    if (!env || !activity)
        return;
    // The activity's own class: FindClass can't see the app's classes from this thread.
    cls = (*env)->GetObjectClass(env, activity);
    id = (*env)->GetStaticMethodID(env, cls, method, arg < 0 ? "()V" : "(Z)V");
    if (id && arg < 0)
        (*env)->CallStaticVoidMethod(env, cls, id);
    else if (id)
        (*env)->CallStaticVoidMethod(env, cls, id, (jboolean)(arg != 0));
    if ((*env)->ExceptionCheck(env))
    {
        (*env)->ExceptionClear(env);
        fprintf(stderr, "JVPPBPort: Java method %s failed\n", method);
    }
    (*env)->DeleteLocalRef(env, cls);
    (*env)->DeleteLocalRef(env, activity);
}

// Closes the app's screen (Back on the main menu): the activity's finish(),
// on Android's own thread.
void PortAndroidFinish(void)
{
    CallActivity("finishApp", -1);
}

// Opens Android's file picker. The Java side copies the chosen file into the
// app's cache folder and hands it over as if dropped on the window
// (SDL_EVENT_DROP_FILE), so the setup screen takes it like a dropped file.
void PortAndroidPickRom(void)
{
    CallActivity("pickRom", -1);
}

// Deletes the copy made by the file picker once the setup screen has read it.
void PortAndroidPickedFileDone(const char *path)
{
    size_t len = strlen(path);

    if (len > strlen(PICKED_NAME) && strcmp(path + len - strlen(PICKED_NAME), PICKED_NAME) == 0)
        remove(path);
}

// Test mode in the emulator: testenv.txt in the app's data folder holds
// JVPPBPORT_ settings, one NAME=value per line, read at the start (Android
// apps get no environment from adb). Delete the file after testing.
void PortAndroidTestEnv(void)
{
    char path[1024], line[1024];
    const char *dir = SDL_GetAndroidExternalStoragePath();
    FILE *f;

    if (!dir)
        return;
    snprintf(path, sizeof(path), "%s/testenv.txt", dir);
    if (!(f = fopen(path, "r")))
        return;
    while (fgets(line, sizeof(line), f))
    {
        char *eq = strchr(line, '=');

        line[strcspn(line, "\r\n")] = '\0';
        if (eq && strncmp(line, "JVPPBPORT_", 10) == 0)
        {
            *eq = '\0';
            setenv(line, eq + 1, 1);
            fprintf(stderr, "JVPPBPort: test setting %s=%s\n", line, eq + 1);
        }
    }
    fclose(f);
}

// The phone's vibration motor (the game's rumble, see PortRumble in
// pad.c): on until told off.
void PortAndroidVibrate(int on)
{
    CallActivity("rumble", on != 0);
}

// The connected controllers' vibration motors, as Android reaches them (for
// pads SDL can't rumble itself). Returns 1 if a controller has one.
int PortAndroidPadVibrate(int on)
{
    JNIEnv *env = SDL_GetAndroidJNIEnv();
    jobject activity = SDL_GetAndroidActivity();
    jclass cls;
    jmethodID id;
    int done = 0;

    if (!env || !activity)
        return 0;
    cls = (*env)->GetObjectClass(env, activity);
    id = (*env)->GetStaticMethodID(env, cls, "rumblePads", "(Z)Z");
    if (id)
        done = (*env)->CallStaticBooleanMethod(env, cls, id, (jboolean)(on != 0));
    if ((*env)->ExceptionCheck(env))
    {
        (*env)->ExceptionClear(env);
        fprintf(stderr, "JVPPBPort: Java method rumblePads failed\n");
        done = 0;
    }
    (*env)->DeleteLocalRef(env, cls);
    (*env)->DeleteLocalRef(env, activity);
    return done;
}
#endif
