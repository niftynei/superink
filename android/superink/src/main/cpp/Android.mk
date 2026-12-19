LOCAL_PATH := $(call my-dir)
SUPERINK := ../../../../..
include $(CLEAR_VARS)
LOCAL_MODULE := superink
LOCAL_CFLAGS := -std=c11 -Wall -Wextra -Werror -fno-math-errno
LOCAL_C_INCLUDES := $(LOCAL_PATH)/$(SUPERINK)/include $(LOCAL_PATH)/$(SUPERINK)/core
LOCAL_SRC_FILES := $(SUPERINK)/core/superink.c ink_jni.c bitmap.c
LOCAL_LDLIBS := -lm -ljnigraphics
include $(BUILD_SHARED_LIBRARY)
