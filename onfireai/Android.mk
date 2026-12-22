#
# ON-FireAI: the assistant of ON-FireLOS.
# Built as packages/apps/ONFireAI (scripts/onfireai-into-tree.sh puts it there).
#

LOCAL_PATH := $(call my-dir)
# The wake word's library and model, when scripts/fetch-onfireai-kws.sh fetched them.
ONFIREAI_KWS := $(wildcard $(LOCAL_PATH)/jni/arm64-v8a/libsherpa-onnx-jni.so)

# ON-FireAI is also updated on its own (Updater, "Apps"), so the version code rises with
# every change, as ON-Jelly's: the time of the last change in UTC, to the minute, with the
# year counted from 2020 (2026-12-22 23:15 is 612222315). From git where onfireai/ is a
# repository of its own, else from version.txt, which scripts/onfireai-into-tree.sh writes.
ONFIREAI_TIME := $(shell TZ=UTC git -C $(LOCAL_PATH) log -1 --date=format-local:%y%m%d%H%M --format=%cd -- . 2>/dev/null)
ifeq ($(ONFIREAI_TIME),)
ONFIREAI_TIME := $(strip $(shell cat $(LOCAL_PATH)/version.txt 2>/dev/null))
endif
ifeq ($(ONFIREAI_TIME),)
$(error ON-FireAI: no version; scripts/onfireai-into-tree.sh writes version.txt)
endif
ONFIREAI_VERSION_CODE := $(shell echo $$(( $(ONFIREAI_TIME) - 2000000000 )))
ONFIREAI_VERSION_NAME := 20$(shell echo $(ONFIREAI_TIME) | cut -c1-2).$(shell echo $(ONFIREAI_TIME) | cut -c3-4).$(shell echo $(ONFIREAI_TIME) | cut -c5-6)-$(shell echo $(ONFIREAI_TIME) | cut -c7-10)

# What the app in the ROM and its update share.
define onfireai-package
LOCAL_MODULE_TAGS := optional
LOCAL_SRC_FILES := $$(call all-java-files-under, src)
LOCAL_RESOURCE_DIR := $$(LOCAL_PATH)/res
LOCAL_ASSET_DIR := $$(LOCAL_PATH)/assets
# The wake word's model is read straight from the APK; stored, not compressed. The speech
# recognition model is not in the APK: ModelStore loads it once when it is wanted.
LOCAL_AAPT_FLAGS := -0 .onnx
LOCAL_AAPT_FLAGS += --version-code $$(ONFIREAI_VERSION_CODE)
LOCAL_AAPT_FLAGS += --version-name $$(ONFIREAI_VERSION_NAME)
# Platform-signed, but not privileged: its signature permissions (media sessions,
# secure settings) come from the certificate, so no privapp whitelist is needed.
LOCAL_CERTIFICATE := platform
LOCAL_PRIVATE_PLATFORM_APIS := true
LOCAL_PROGUARD_ENABLED := disabled
ifneq ($$(ONFIREAI_KWS),)
LOCAL_JNI_SHARED_LIBRARIES := libsherpa-onnx-jni libonfireai-aec
LOCAL_MULTILIB := 64
endif
endef

# The app in the ROM: its libraries go to /system/lib64.
include $(CLEAR_VARS)
LOCAL_PACKAGE_NAME := ONFireAI
$(eval $(onfireai-package))
include $(BUILD_PACKAGE)

# The same app as an update (Updater, "Apps"; mka ONFireAIUpdate): an update lives in /data
# and may not load libraries from /system/lib64, so this one carries them in the APK. Not
# part of the ROM.
include $(CLEAR_VARS)
LOCAL_PACKAGE_NAME := ONFireAIUpdate
$(eval $(onfireai-package))
LOCAL_MODULE_PATH := $(TARGET_OUT_DATA_APPS)
include $(BUILD_PACKAGE)

ifneq ($(ONFIREAI_KWS),)
include $(CLEAR_VARS)
LOCAL_MODULE := libsherpa-onnx-jni
LOCAL_MODULE_CLASS := SHARED_LIBRARIES
LOCAL_MODULE_SUFFIX := .so
LOCAL_SRC_FILES := jni/arm64-v8a/libsherpa-onnx-jni.so
LOCAL_MULTILIB := 64
LOCAL_MODULE_TARGET_ARCH := arm64
LOCAL_STRIP_MODULE := false
include $(BUILD_PREBUILT)
endif

# The echo canceller for the wake word: Speex's (BSD, jni/speex) and its JNI side.
include $(CLEAR_VARS)
LOCAL_MODULE := libonfireai-aec
LOCAL_SRC_FILES := jni/aec/aec_jni.c \
    jni/speex/mdf.c \
    jni/speex/preprocess.c \
    jni/speex/fftwrap.c \
    jni/speex/smallft.c \
    jni/speex/filterbank.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/jni/aec $(LOCAL_PATH)/jni/speex $(LOCAL_PATH)/jni/speex/include
LOCAL_CFLAGS := -DHAVE_CONFIG_H -O2 -Wno-unused-parameter -Wno-unused-variable -Wno-sign-compare
LOCAL_SHARED_LIBRARIES := liblog
LOCAL_SDK_VERSION := 28
LOCAL_MULTILIB := 64
include $(BUILD_SHARED_LIBRARY)
