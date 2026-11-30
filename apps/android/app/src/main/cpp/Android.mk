LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := scrctl_frame_bitmap
LOCAL_SRC_FILES := frame_bitmap.c
LOCAL_LDLIBS := -ljnigraphics
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
include $(BUILD_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := scrctl_vulkan_surface
LOCAL_SRC_FILES := vulkan_surface.cpp
LOCAL_CPPFLAGS := -std=c++17
LOCAL_LDLIBS := -lvulkan -landroid -ldl -llog
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
scrctl_shader_dir := $(TARGET_OBJS)/$(LOCAL_MODULE)/generated
scrctl_shader := $(scrctl_shader_dir)/dct_surface_spv.inc
$(scrctl_shader): $(LOCAL_PATH)/dct_surface.comp
	$(hide) $(call host-mkdir,$(dir $@))
	$(hide) $(NDK_ROOT)/shader-tools/$(HOST_TAG64)/glslc$(HOST_EXEEXT) -O -mfmt=c -o $@ $<
LOCAL_C_INCLUDES := $(scrctl_shader_dir) \
    $(LOCAL_PATH)/../../../../../../vendor/scrctl/core/crates/rfb-ffi/include
$(TARGET_OBJS)/$(LOCAL_MODULE)/vulkan_surface.o: $(scrctl_shader)
include $(BUILD_SHARED_LIBRARY)
