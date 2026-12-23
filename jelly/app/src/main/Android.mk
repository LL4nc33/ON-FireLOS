#
# Copyright (C) 2017-2018 The LineageOS Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

LOCAL_PATH := $(call my-dir)

# androidx.webkit 1.10.0, fetched by scripts/fetch-androidx-webkit.sh: the
# tree's 1.0.0-alpha1 predates document start scripts, profiles and force dark.
include $(CLEAR_VARS)
LOCAL_MODULE := jelly-androidx-webkit
LOCAL_MODULE_CLASS := JAVA_LIBRARIES
LOCAL_SRC_FILES := ../../libs/androidx-webkit-1.10.0.aar
LOCAL_UNINSTALLABLE_MODULE := true
LOCAL_SDK_VERSION := current
LOCAL_USE_AAPT2 := true
include $(BUILD_PREBUILT)

include $(CLEAR_VARS)

LOCAL_RESOURCE_DIR := $(LOCAL_PATH)/res

LOCAL_SRC_FILES := \
    $(call all-java-files-under, java) \
    $(call all-java-files-under, java_lineage)

LOCAL_USE_AAPT2 := true

LOCAL_STATIC_ANDROID_LIBRARIES := \
    androidx.annotation_annotation \
    androidx.appcompat_appcompat \
    androidx.cardview_cardview \
    androidx.palette_palette \
    androidx.recyclerview_recyclerview \
    androidx.swiperefreshlayout_swiperefreshlayout \
    androidx.transition_transition \
    com.google.android.material_material \
    jelly-androidx-webkit

LOCAL_PACKAGE_NAME := Jelly

LOCAL_PRIVATE_PLATFORM_APIS := true

LOCAL_PROGUARD_FLAG_FILES := ../../proguard-rules.pro

# ON-FireLOS: ON-Jelly is also updated on its own (Updater, "Apps"), so the
# version code has to rise with every change, whether it comes with the ROM
# or as an app update. It is the time of the last change in UTC, to the
# minute, with the year counted from 2020: 2026-12-11 15:30 is 612111530.
# That stays below the 32-bit limit until 2041. A ROM that carries an older
# ON-Jelly than an installed update leaves the update in place, a newer one
# replaces it. The version name is the same time as people read it.
# scripts/jelly-into-tree.sh writes version.txt. Not from git here: in a
# LineageOS tree this folder is still LineageOS' own checkout of Jelly, whose
# last commit is years older.
JELLY_TIME := $(strip $(shell cat $(LOCAL_PATH)/../../../version.txt 2>/dev/null))
ifeq ($(JELLY_TIME),)
$(error ON-Jelly: no version; scripts/jelly-into-tree.sh writes version.txt)
endif
JELLY_VERSION_CODE := $(shell echo $$(( $(JELLY_TIME) - 2000000000 )))
JELLY_VERSION_NAME := 20$(shell echo $(JELLY_TIME) | cut -c1-2).$(shell echo $(JELLY_TIME) | cut -c3-4).$(shell echo $(JELLY_TIME) | cut -c5-6)-$(shell echo $(JELLY_TIME) | cut -c7-10)
LOCAL_AAPT_FLAGS += --version-code $(JELLY_VERSION_CODE)
LOCAL_AAPT_FLAGS += --version-name $(JELLY_VERSION_NAME)

include $(BUILD_PACKAGE)
