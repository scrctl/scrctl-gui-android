#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <vulkan/vulkan.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <dlfcn.h>
#include <algorithm>
#include <array>
#include <climits>
#include <cstring>
#include <cstddef>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <vector>

#include "scrctl_dct_backend.h"

namespace {
constexpr uint32_t shader[] =
#include "dct_surface_spv.inc"
;
static_assert(sizeof(ScrctlPackedDctJob) == 76);
static_assert(offsetof(ScrctlPackedDctJob, dc) == 68);
static_assert(offsetof(ScrctlPackedDctJob, chroma) == 72);
constexpr uint32_t rangeBytes = 4 * sizeof(uint32_t);
constexpr uint32_t quantBytes = 64;
constexpr VkFormat bgra = VK_FORMAT_B8G8R8A8_UNORM;
constexpr uint64_t timeout = 500000000; // Never block the viewer indefinitely on a lost window.

bool ok(VkResult result, const char* operation) {
    if (result == VK_SUCCESS) return true;
    __android_log_print(ANDROID_LOG_WARN, "ScrctlVulkan", "%s: %d", operation, result);
    return false;
}
#define CHECK(call) if (!ok((call), #call)) return false

struct Buffer {
    VkBuffer vk{};
    VkDeviceMemory memory{};
    void* data{};
    VkDeviceSize bytes{};
    bool nonCoherent{};
};
struct Framebuffer {
    Buffer pixels;
    uint32_t width{}, height{};
    uint64_t sequence{};
};
struct ComputeSlot {
    Buffer jobs;
    VkDescriptorSet descriptors{};
    VkCommandBuffer command{};
    VkFence fence{};
    bool pending{};
};

class Renderer {
    ANativeWindow* window;
    VkInstance instance{};
    VkSurfaceKHR surface{};
    VkPhysicalDevice gpu{};
    VkPhysicalDeviceProperties properties{};
    VkPhysicalDeviceMemoryProperties memory{};
    VkDevice device{};
    uint32_t family{};
    VkQueue queue{};
    VkSwapchainKHR swapchain{};
    VkExtent2D extent{};
    std::vector<VkImage> images;
    std::vector<VkSemaphore> ready;
    VkSemaphore acquired{};
    VkCommandPool pool{};
    VkCommandBuffer presentCommand{};
    VkFence presentFence{};
    VkBuffer presentedBuffer{};
    VkDescriptorSetLayout descriptorLayout{};
    VkPipelineLayout pipelineLayout{};
    VkPipeline pipeline{};
    VkDescriptorPool descriptors{};
    std::array<ComputeSlot, 2> compute{};
    size_t nextSlot{};
    std::array<Framebuffer, 2> frames{};
    Framebuffer software{};
    unsigned active{};
    bool writing{}, complete{}, dead{};
    uint64_t registration{}, writer{};
    unsigned overlapSamples{};
    bool loggedOverlap{}, loggedDirect{};
    VkImage sourceImage{};
    VkDeviceMemory sourceMemory{};
    VkExtent2D sourceExtent{};
    std::mutex mutex;

    uint32_t memoryType(uint32_t mask, VkMemoryPropertyFlags required,
                        VkMemoryPropertyFlags preferred) const {
        uint32_t found = UINT32_MAX;
        for (uint32_t i = 0; i < memory.memoryTypeCount; ++i) {
            auto flags = memory.memoryTypes[i].propertyFlags;
            if ((mask & (1u << i)) && (flags & required) == required) {
                if ((flags & preferred) == preferred) return i;
                if (found == UINT32_MAX) found = i;
            }
        }
        return found;
    }

    void release(Buffer& b) {
        if (b.data) vkUnmapMemory(device, b.memory);
        vkDestroyBuffer(device, b.vk, nullptr);
        vkFreeMemory(device, b.memory, nullptr);
        b = {};
    }

    // Readback may use a cached heap without host coherence on mobile GPUs.
    // Every buffer owns a dedicated, fully mapped allocation, so the entire
    // range is valid even when its size is not a multiple of nonCoherentAtomSize.
    enum class PixelSync { Flush, Invalidate };
    bool syncPixels(const Buffer& b, PixelSync operation) {
        if (!b.nonCoherent) return true;
        VkMappedMemoryRange range{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE};
        range.memory = b.memory;
        range.size = VK_WHOLE_SIZE;
        if (operation == PixelSync::Flush)
            return ok(vkFlushMappedMemoryRanges(device, 1, &range), "flush pixels");
        return ok(vkInvalidateMappedMemoryRanges(device, 1, &range), "invalidate pixels");
    }

    bool mapped(Buffer& b, VkDeviceSize bytes, VkBufferUsageFlags usage, bool readback = false) {
        if (!bytes || bytes > SIZE_MAX || bytes > properties.limits.maxStorageBufferRange)
            return false;
        if (b.bytes >= bytes) return true;
        release(b);
        VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        info.size = bytes;
        info.usage = usage;
        CHECK(vkCreateBuffer(device, &info, nullptr, &b.vk));
        VkMemoryRequirements req;
        vkGetBufferMemoryRequirements(device, b.vk, &req);
        VkMemoryAllocateInfo alloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        alloc.allocationSize = req.size;
        alloc.memoryTypeIndex = memoryType(req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
            VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, VK_MEMORY_PROPERTY_HOST_CACHED_BIT);
        // Only decoded pixels are copied back to Core. Keep uploads coherent.
        if (readback) {
            auto cached = memoryType(req.memoryTypeBits,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_CACHED_BIT,
                VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            if (cached != UINT32_MAX) alloc.memoryTypeIndex = cached;
        }
        if (alloc.memoryTypeIndex == UINT32_MAX) return false;
        b.nonCoherent = !(memory.memoryTypes[alloc.memoryTypeIndex].propertyFlags &
                          VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        CHECK(vkAllocateMemory(device, &alloc, nullptr, &b.memory));
        CHECK(vkBindBufferMemory(device, b.vk, b.memory, 0));
        CHECK(vkMapMemory(device, b.memory, 0, VK_WHOLE_SIZE, 0, &b.data));
        b.bytes = bytes;
        return true;
    }

    bool waitPresentation() {
        if (presentedBuffer) {
            CHECK(vkWaitForFences(device, 1, &presentFence, VK_TRUE, timeout));
            presentedBuffer = {};
        }
        return true;
    }

    bool desktop(Framebuffer& f, uint32_t w, uint32_t h) {
        if (!w || !h || w > properties.limits.maxImageDimension2D ||
            h > properties.limits.maxImageDimension2D) return false;
        if (f.pixels.vk && f.pixels.vk == presentedBuffer && !waitPresentation()) return false;
        const bool readback = &f != &software;
        if (!mapped(f.pixels, uint64_t(w) * h * 4,
                    VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    readback)) return false;
        if (w != f.width || h != f.height) {
            f.width = w;
            f.height = h;
            f.sequence = 0;
            std::memset(f.pixels.data, 0, size_t(w) * h * 4);
            if (!syncPixels(f.pixels, PixelSync::Flush)) {
                dead = true;
                return false;
            }
        }
        return true;
    }

    bool openDevice() {
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pApplicationName = "Scrctl";
        app.apiVersion = VK_API_VERSION_1_0;
        const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
        VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ci.pApplicationInfo = &app;
        ci.enabledExtensionCount = 2;
        ci.ppEnabledExtensionNames = extensions;
        CHECK(vkCreateInstance(&ci, nullptr, &instance));
        VkAndroidSurfaceCreateInfoKHR win{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
        win.window = window;
        CHECK(vkCreateAndroidSurfaceKHR(instance, &win, nullptr, &surface));
        uint32_t count = 0;
        CHECK(vkEnumeratePhysicalDevices(instance, &count, nullptr));
        std::vector<VkPhysicalDevice> devices(count);
        CHECK(vkEnumeratePhysicalDevices(instance, &count, devices.data()));
        for (auto candidate : devices) {
            uint32_t n = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &n, nullptr);
            std::vector<VkQueueFamilyProperties> props(n);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &n, props.data());
            for (uint32_t i = 0; i < n; ++i) {
                VkBool32 supported{};
                auto r = vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, surface, &supported);
                if (r == VK_SUCCESS && supported && (props[i].queueFlags & VK_QUEUE_COMPUTE_BIT) &&
                    (props[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) {
                    gpu = candidate;
                    family = i;
                    break;
                }
            }
            if (gpu) break;
        }
        if (!gpu) return false;
        vkGetPhysicalDeviceProperties(gpu, &properties);
        vkGetPhysicalDeviceMemoryProperties(gpu, &memory);
        float priority = 1.f;
        VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        q.queueFamilyIndex = family;
        q.queueCount = 1;
        q.pQueuePriorities = &priority;
        const char* swap = VK_KHR_SWAPCHAIN_EXTENSION_NAME;
        VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
        di.queueCreateInfoCount = 1;
        di.pQueueCreateInfos = &q;
        di.enabledExtensionCount = 1;
        di.ppEnabledExtensionNames = &swap;
        CHECK(vkCreateDevice(gpu, &di, nullptr, &device));
        vkGetDeviceQueue(device, family, 0, &queue);
        VkCommandPoolCreateInfo c{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        c.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        c.queueFamilyIndex = family;
        CHECK(vkCreateCommandPool(device, &c, nullptr, &pool));
        return true;
    }

    bool openSwapchain() {
        VkSurfaceCapabilitiesKHR caps;
        CHECK(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu, surface, &caps));
        if (!(caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT)) return false;
        VkFormatProperties src;
        vkGetPhysicalDeviceFormatProperties(gpu, bgra, &src);
        if (!(src.optimalTilingFeatures & VK_FORMAT_FEATURE_BLIT_SRC_BIT)) return false;
        uint32_t n = 0;
        CHECK(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, &n, nullptr));
        std::vector<VkSurfaceFormatKHR> formats(n);
        CHECK(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, &n, formats.data()));
        auto selected = std::find_if(formats.begin(), formats.end(), [&](auto f) {
            VkFormatProperties dst;
            vkGetPhysicalDeviceFormatProperties(gpu, f.format, &dst);
            return (f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == bgra) &&
                (dst.optimalTilingFeatures & VK_FORMAT_FEATURE_BLIT_DST_BIT);
        });
        if (selected == formats.end()) return false;
        extent = caps.currentExtent;
        if (extent.width == UINT32_MAX) {
            int width = ANativeWindow_getWidth(window), height = ANativeWindow_getHeight(window);
            if (width <= 0 || height <= 0) return false;
            extent.width = std::clamp(uint32_t(width), caps.minImageExtent.width, caps.maxImageExtent.width);
            extent.height = std::clamp(uint32_t(height), caps.minImageExtent.height, caps.maxImageExtent.height);
        }
        if (!extent.width || !extent.height) return false;
        VkSwapchainCreateInfoKHR sc{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
        sc.surface = surface;
        sc.minImageCount = caps.maxImageCount ? std::min(caps.minImageCount + 1, caps.maxImageCount)
                                               : caps.minImageCount + 1;
        sc.imageFormat = selected->format;
        sc.imageColorSpace = selected->colorSpace;
        sc.imageExtent = extent;
        sc.imageArrayLayers = 1;
        sc.imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        sc.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
        sc.preTransform = caps.currentTransform;
        sc.compositeAlpha = static_cast<VkCompositeAlphaFlagBitsKHR>(
            caps.supportedCompositeAlpha & (~caps.supportedCompositeAlpha + 1));
        sc.presentMode = VK_PRESENT_MODE_FIFO_KHR;
        sc.clipped = VK_TRUE;
        CHECK(vkCreateSwapchainKHR(device, &sc, nullptr, &swapchain));
        CHECK(vkGetSwapchainImagesKHR(device, swapchain, &n, nullptr));
        images.resize(n);
        ready.resize(n);
        CHECK(vkGetSwapchainImagesKHR(device, swapchain, &n, images.data()));
        VkSemaphoreCreateInfo sem{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        for (auto& r : ready) { CHECK(vkCreateSemaphore(device, &sem, nullptr, &r)); }
        CHECK(vkCreateSemaphore(device, &sem, nullptr, &acquired));
        return true;
    }

    bool openPipeline() {
        VkDescriptorSetLayoutBinding bindings[2]{};
        for (uint32_t i = 0; i < 2; ++i) {
            bindings[i].binding = i;
            bindings[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            bindings[i].descriptorCount = 1;
            bindings[i].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
        }
        VkDescriptorSetLayoutCreateInfo dl{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        dl.bindingCount = 2;
        dl.pBindings = bindings;
        CHECK(vkCreateDescriptorSetLayout(device, &dl, nullptr, &descriptorLayout));
        VkPushConstantRange range{VK_SHADER_STAGE_COMPUTE_BIT, 0, rangeBytes + quantBytes};
        VkPipelineLayoutCreateInfo pl{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        pl.setLayoutCount = 1;
        pl.pSetLayouts = &descriptorLayout;
        pl.pushConstantRangeCount = 1;
        pl.pPushConstantRanges = &range;
        CHECK(vkCreatePipelineLayout(device, &pl, nullptr, &pipelineLayout));
        VkShaderModuleCreateInfo moduleInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        moduleInfo.codeSize = sizeof(shader);
        moduleInfo.pCode = shader;
        VkShaderModule module{};
        CHECK(vkCreateShaderModule(device, &moduleInfo, nullptr, &module));
        VkComputePipelineCreateInfo pc{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
        pc.layout = pipelineLayout;
        pc.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        pc.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
        pc.stage.module = module;
        pc.stage.pName = "main";
        auto status = vkCreateComputePipelines(device, {}, 1, &pc, nullptr, &pipeline);
        vkDestroyShaderModule(device, module, nullptr);
        if (!ok(status, "create DCT compute pipeline")) return false;
        VkDescriptorPoolSize poolSize{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, uint32_t(2 * compute.size())};
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        dp.maxSets = compute.size();
        dp.poolSizeCount = 1;
        dp.pPoolSizes = &poolSize;
        CHECK(vkCreateDescriptorPool(device, &dp, nullptr, &descriptors));
        VkDescriptorSetAllocateInfo ds{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        ds.descriptorPool = descriptors;
        ds.descriptorSetCount = 1;
        ds.pSetLayouts = &descriptorLayout;
        VkCommandBufferAllocateInfo cb{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        cb.commandPool = pool;
        cb.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        cb.commandBufferCount = 1;
        VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        for (auto& slot : compute) {
            CHECK(vkAllocateDescriptorSets(device, &ds, &slot.descriptors));
            CHECK(vkAllocateCommandBuffers(device, &cb, &slot.command));
            CHECK(vkCreateFence(device, &fi, nullptr, &slot.fence));
        }
        CHECK(vkAllocateCommandBuffers(device, &cb, &presentCommand));
        CHECK(vkCreateFence(device, &fi, nullptr, &presentFence));
        return true;
    }

    bool waitSlot(ComputeSlot& slot) {
        if (slot.pending) {
            CHECK(vkWaitForFences(device, 1, &slot.fence, VK_TRUE, timeout));
            slot.pending = false;
        }
        return true;
    }

    bool recordDct(const ScrctlPackedDctJob* jobs, uint32_t count, const uint8_t* quant) {
        if (!count) return true;
        auto& f = frames[active];
        auto& slot = compute[nextSlot++ % compute.size()];
        auto bytes = uint64_t(count) * sizeof(*jobs);
        if (!waitSlot(slot) || !mapped(slot.jobs, bytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT)) return false;
        if (!loggedOverlap && overlapSamples++ < 64) {
            for (auto& other : compute) {
                if (&other != &slot && other.pending && vkGetFenceStatus(device, other.fence) == VK_NOT_READY) {
                    __android_log_print(ANDROID_LOG_INFO, "ScrctlVulkan",
                                        "Received next coefficients before previous GPU batch completed");
                    loggedOverlap = true;
                    break;
                }
            }
        }
        std::memcpy(slot.jobs.data, jobs, size_t(bytes));
        VkDescriptorBufferInfo buffers[2]{{slot.jobs.vk, 0, bytes},
                                          {f.pixels.vk, 0, uint64_t(f.width) * f.height * 4}};
        VkWriteDescriptorSet writes[2]{};
        for (uint32_t i = 0; i < 2; ++i) {
            writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
            writes[i].dstSet = slot.descriptors;
            writes[i].dstBinding = i;
            writes[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            writes[i].descriptorCount = 1;
            writes[i].pBufferInfo = &buffers[i];
        }
        vkUpdateDescriptorSets(device, 2, writes, 0, nullptr);
        auto cmd = slot.command;
        CHECK(vkResetCommandBuffer(cmd, 0));
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        CHECK(vkBeginCommandBuffer(cmd, &begin));
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, 1,
                                &slot.descriptors, 0, nullptr);
        // Copy the table once per command buffer. Range updates only replace
        // the first four words. The source byte array need not be aligned.
        uint32_t table[quantBytes / sizeof(uint32_t)];
        std::memcpy(table, quant, sizeof(table));
        vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, rangeBytes, sizeof(table), table);
        // Distinct jobs in a rectangle target disjoint tiles.
        uint32_t limit = std::min(properties.limits.maxComputeWorkGroupCount[0], UINT32_MAX / 8) * 8;
        for (uint32_t first = 0; first < count;) {
            uint32_t n = std::min(limit, count - first);
            uint32_t args[]{first, n, f.width, f.height};
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(args), args);
            vkCmdDispatch(cmd, (n + 7) / 8, 1, 1);
            first += n;
        }
        VkMemoryBarrier barrier{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        barrier.srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT;
        barrier.dstAccessMask = VK_ACCESS_HOST_READ_BIT | VK_ACCESS_TRANSFER_READ_BIT;
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                             VK_PIPELINE_STAGE_HOST_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT,
                             0, 1, &barrier, 0, nullptr, 0, nullptr);
        CHECK(vkEndCommandBuffer(cmd));
        CHECK(vkResetFences(device, 1, &slot.fence));
        VkSubmitInfo sub{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        sub.commandBufferCount = 1;
        sub.pCommandBuffers = &cmd;
        CHECK(vkQueueSubmit(queue, 1, &sub, slot.fence));
        slot.pending = true;
        return true;
    }

    bool sizeSource(uint32_t w, uint32_t h) {
        if (sourceImage && sourceExtent.width == w && sourceExtent.height == h) return true;
        vkDestroyImage(device, sourceImage, nullptr);
        vkFreeMemory(device, sourceMemory, nullptr);
        sourceImage = {};
        sourceMemory = {};
        sourceExtent = {};
        VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ci.imageType = VK_IMAGE_TYPE_2D;
        ci.format = bgra;
        ci.extent = {w, h, 1};
        ci.mipLevels = ci.arrayLayers = 1;
        ci.samples = VK_SAMPLE_COUNT_1_BIT;
        ci.tiling = VK_IMAGE_TILING_OPTIMAL;
        ci.usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        CHECK(vkCreateImage(device, &ci, nullptr, &sourceImage));
        VkMemoryRequirements req;
        vkGetImageMemoryRequirements(device, sourceImage, &req);
        VkMemoryAllocateInfo ma{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        ma.allocationSize = req.size;
        ma.memoryTypeIndex = memoryType(req.memoryTypeBits, 0, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        if (ma.memoryTypeIndex == UINT32_MAX) return false;
        CHECK(vkAllocateMemory(device, &ma, nullptr, &sourceMemory));
        CHECK(vkBindImageMemory(device, sourceImage, sourceMemory, 0));
        sourceExtent = {w, h};
        return true;
    }

    static void transition(VkCommandBuffer cmd, VkImage img, VkImageLayout from, VkImageLayout to,
                           VkAccessFlags src, VkAccessFlags dst,
                           VkPipelineStageFlags before, VkPipelineStageFlags after) {
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.image = img;
        b.oldLayout = from;
        b.newLayout = to;
        b.srcAccessMask = src;
        b.dstAccessMask = dst;
        b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        vkCmdPipelineBarrier(cmd, before, after, 0, 0, nullptr, 0, nullptr, 1, &b);
    }

    bool draw(Framebuffer& f, uint32_t x, uint32_t y, uint32_t w, uint32_t h) {
        if (!w || !h || x > f.width || y > f.height || w > f.width - x || h > f.height - y)
            return false;
        if (!waitPresentation() || !sizeSource(w, h)) return false;
        uint32_t index;
        auto acq = vkAcquireNextImageKHR(device, swapchain, timeout, acquired, {}, &index);
        if (acq != VK_SUBOPTIMAL_KHR && !ok(acq, "acquire window image")) return false;
        auto cmd = presentCommand;
        CHECK(vkResetCommandBuffer(cmd, 0));
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        CHECK(vkBeginCommandBuffer(cmd, &begin));
        transition(cmd, sourceImage, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                   0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkBufferImageCopy copy{};
        copy.bufferOffset = (uint64_t(y) * f.width + x) * 4;
        copy.bufferRowLength = f.width;
        copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.imageExtent = {w, h, 1};
        vkCmdCopyBufferToImage(cmd, f.pixels.vk, sourceImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
        transition(cmd, sourceImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                   VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                   VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        transition(cmd, images[index], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                   0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageBlit blit{};
        blit.srcSubresource = blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        blit.srcOffsets[1] = {int32_t(w), int32_t(h), 1};
        blit.dstOffsets[1] = {int32_t(extent.width), int32_t(extent.height), 1};
        vkCmdBlitImage(cmd, sourceImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, images[index],
                       VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
        transition(cmd, images[index], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                   VK_ACCESS_TRANSFER_WRITE_BIT, 0, VK_PIPELINE_STAGE_TRANSFER_BIT,
                   VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
        CHECK(vkEndCommandBuffer(cmd));
        CHECK(vkResetFences(device, 1, &presentFence));
        VkSubmitInfo sub{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        VkPipelineStageFlags wait = VK_PIPELINE_STAGE_TRANSFER_BIT;
        sub.waitSemaphoreCount = 1;
        sub.pWaitSemaphores = &acquired;
        sub.pWaitDstStageMask = &wait;
        sub.commandBufferCount = 1;
        sub.pCommandBuffers = &cmd;
        sub.signalSemaphoreCount = 1;
        sub.pSignalSemaphores = &ready[index];
        CHECK(vkQueueSubmit(queue, 1, &sub, presentFence));
        presentedBuffer = f.pixels.vk;
        VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
        pi.waitSemaphoreCount = 1;
        pi.pWaitSemaphores = &ready[index];
        pi.swapchainCount = 1;
        pi.pSwapchains = &swapchain;
        pi.pImageIndices = &index;
        auto r = vkQueuePresentKHR(queue, &pi);
        return r == VK_SUBOPTIMAL_KHR || ok(r, "present window image");
    }

public:
    explicit Renderer(ANativeWindow* nativeWindow) : window(nativeWindow) {}
    bool open() { return openDevice() && openSwapchain() && openPipeline(); }

    ~Renderer() {
        if (device) {
            vkDeviceWaitIdle(device);
            // The command pool owns all command buffers, including partial initialization.
            vkDestroyCommandPool(device, pool, nullptr);
            for (auto& slot : compute) {
                vkDestroyFence(device, slot.fence, nullptr);
                release(slot.jobs);
            }
            vkDestroyFence(device, presentFence, nullptr);
            vkDestroyDescriptorPool(device, descriptors, nullptr);
            vkDestroyPipeline(device, pipeline, nullptr);
            vkDestroyPipelineLayout(device, pipelineLayout, nullptr);
            vkDestroyDescriptorSetLayout(device, descriptorLayout, nullptr);
            for (auto& f : frames) release(f.pixels);
            release(software.pixels);
            vkDestroyImage(device, sourceImage, nullptr);
            vkFreeMemory(device, sourceMemory, nullptr);
            for (auto r : ready) vkDestroySemaphore(device, r, nullptr);
            vkDestroySemaphore(device, acquired, nullptr);
            vkDestroySwapchainKHR(device, swapchain, nullptr);
            vkDestroyDevice(device, nullptr);
        }
        if (instance) {
            vkDestroySurfaceKHR(instance, surface, nullptr);
            vkDestroyInstance(instance, nullptr);
        }
        if (window) ANativeWindow_release(window);
    }

    void retire() {
        std::lock_guard lock(mutex);
        dead = true;
        // Core may retain this renderer until a pending decode terminates. Release the
        // window immediately so that a new renderer can attach to the same TextureView.
        vkDeviceWaitIdle(device);
        vkDestroySwapchainKHR(device, swapchain, nullptr);
        swapchain = VK_NULL_HANDLE;
        vkDestroySurfaceKHR(instance, surface, nullptr);
        surface = VK_NULL_HANDLE;
        ANativeWindow_release(window);
        window = nullptr;
    }
    uint64_t registerSession() {
        std::lock_guard lock(mutex);
        for (auto& f : frames) f.sequence = 0;
        complete = false;
        return ++registration;
    }
    uint8_t* begin(uint64_t generation, uint32_t w, uint32_t h) {
        std::lock_guard lock(mutex);
        if (dead || writing || generation != registration) return nullptr;
        active ^= 1;
        auto& frame = frames[active];
        complete = false;
        frame.sequence = 0;
        if (!desktop(frame, w, h)) return nullptr;
        writer = generation;
        writing = true;
        return static_cast<uint8_t*>(frame.pixels.data);
    }
    bool submit(uint64_t generation, const ScrctlPackedDctJob* jobs, uint32_t count, const uint8_t* quant) {
        std::lock_guard lock(mutex);
        if (dead || !writing || writer != generation || generation != registration) return false;
        if (!recordDct(jobs, count, quant)) dead = true;
        return !dead;
    }
    bool finish(uint64_t generation) {
        std::lock_guard lock(mutex);
        if (!writing || writer != generation) return false;
        for (auto& slot : compute) {
            if (!waitSlot(slot)) {
                // Core may reclaim/read the mapped framebuffer as soon as this callback returns.
                vkDeviceWaitIdle(device);
                dead = true;
                break;
            }
        }
        // The compute-to-host barrier and every submitted fence precede CPU reads.
        if (!dead && !syncPixels(frames[active].pixels, PixelSync::Invalidate)) dead = true;
        return !dead && generation == registration;
    }
    void end(uint64_t generation, bool valid) {
        std::lock_guard lock(mutex);
        if (!writing || writer != generation) return;
        // Core fills non-DCT tiles on the host between finish and end.
        // Flush before presentation or reusing the allocation for a new frame.
        if (valid && !dead && !syncPixels(frames[active].pixels, PixelSync::Flush)) dead = true;
        complete = valid && !dead && generation == registration;
        writing = false;
    }
    void publish(uint64_t generation, uint64_t seq) {
        std::lock_guard lock(mutex);
        if (generation == registration && complete && !writing && !dead) frames[active].sequence = seq;
    }
    bool presentDecoded(uint64_t seq, uint32_t x, uint32_t y, uint32_t w, uint32_t h) {
        std::lock_guard lock(mutex);
        if (!seq || dead) return false;
        for (auto& f : frames) {
            if (f.sequence == seq) {
                if (!draw(f, x, y, w, h)) dead = true;
                if (!dead && !loggedDirect) {
                    __android_log_print(ANDROID_LOG_INFO, "ScrctlVulkan",
                                        "Presented decoded DCT Surface sequence=%llu desktop=%ux%u",
                                        static_cast<unsigned long long>(seq), f.width, f.height);
                    loggedDirect = true;
                }
                return !dead;
            }
        }
        return false;
    }
    bool patch(const uint8_t* src, uint32_t x, uint32_t y, uint32_t w, uint32_t h,
               uint32_t viewW, uint32_t viewH) {
        std::lock_guard lock(mutex);
        if (dead || x > viewW || y > viewH || w > viewW-x || h > viewH-y ||
            !desktop(software, viewW, viewH)) return false;
        auto* dst = static_cast<uint8_t*>(software.pixels.data) + (size_t(y)*viewW+x)*4;
        for (uint32_t row = 0; row < h; ++row)
            std::memcpy(dst + size_t(row)*viewW*4, src + size_t(row)*w*4, size_t(w)*4);
        return true;
    }
    bool presentSoftware() {
        std::lock_guard lock(mutex);
        if (dead || !software.pixels.data) return false;
        if (!draw(software, 0, 0, software.width, software.height)) dead = true;
        return !dead;
    }
};

using Owner = std::shared_ptr<Renderer>;
std::mutex handlesMutex;
std::unordered_map<jlong, Owner> handles;
jlong nextHandle = 1;
Owner lookup(jlong id) {
    std::lock_guard lock(handlesMutex);
    auto it = handles.find(id);
    return it == handles.end() ? nullptr : it->second;
}

struct Registration {
    Owner renderer;
    uint64_t generation;
};

const ScrctlPackedDctCallbacks callbacks{
    [](void* ctx, uint32_t w, uint32_t h) {
        auto& c = *static_cast<Registration*>(ctx);
        return c.renderer->begin(c.generation, w, h);
    },
    [](void* ctx, const ScrctlPackedDctJob* jobs, uint32_t n, const uint8_t* quant) -> uint8_t {
        auto& c = *static_cast<Registration*>(ctx);
        return c.renderer->submit(c.generation, jobs, n, quant);
    },
    [](void* ctx) -> uint8_t {
        auto& c = *static_cast<Registration*>(ctx);
        return c.renderer->finish(c.generation);
    },
    [](void* ctx, uint8_t valid) {
        auto& c = *static_cast<Registration*>(ctx);
        c.renderer->end(c.generation, valid != 0);
    },
    [](void* ctx, uint64_t seq) {
        auto& c = *static_cast<Registration*>(ctx);
        c.renderer->publish(c.generation, seq);
    },
    [](void* ctx) { delete static_cast<Registration*>(ctx); },
};

struct CoreSymbols {
    decltype(&scrctl_dct_register_packed) registerDct{};
    decltype(&scrctl_dct_discard) discard{};
    CoreSymbols() {
        if (void* lib = dlopen("librfb_ffi.so", RTLD_NOW | RTLD_LOCAL)) {
            registerDct = reinterpret_cast<decltype(registerDct)>(dlsym(lib, "scrctl_dct_register_packed"));
            discard = reinterpret_cast<decltype(discard)>(dlsym(lib, "scrctl_dct_discard"));
        }
    }
};
CoreSymbols& core() {
    static CoreSymbols symbols;
    return symbols;
}
} // namespace

#define JNI_METHOD(name) Java_org_scrctl_android_gui_session_NativeVulkanSurface_##name
extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(create)(JNIEnv* env, jobject, jobject surface) {
    if (!surface) return 0;
    auto* window = ANativeWindow_fromSurface(env, surface);
    if (!window) return 0;
    auto renderer = std::make_shared<Renderer>(window);
    if (!renderer->open()) return 0;
    std::lock_guard lock(handlesMutex);
    auto id = nextHandle++;
    handles.emplace(id, std::move(renderer));
    return id;
}
extern "C" JNIEXPORT void JNICALL JNI_METHOD(destroy)(JNIEnv*, jobject, jlong id) {
    Owner r;
    {
        std::lock_guard lock(handlesMutex);
        auto it = handles.find(id);
        if (it == handles.end()) return;
        r = std::move(it->second);
        handles.erase(it);
    }
    r->retire();
}
extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(registerDecoder)(JNIEnv*, jobject, jlong id) {
    Owner r = lookup(id);
    auto& symbols = core();
    if (!r || !symbols.registerDct || !symbols.discard) return 0;
    auto owner = std::make_unique<Registration>(Registration{r, r->registerSession()});
    auto token = symbols.registerDct(owner.get(), &callbacks);
    if (token) owner.release();
    return static_cast<jlong>(token);
}
extern "C" JNIEXPORT void JNICALL JNI_METHOD(discardDecoder)(JNIEnv*, jobject, jlong token) {
    if (auto discard = core().discard) discard(static_cast<uint64_t>(token));
}
extern "C" JNIEXPORT jboolean JNICALL JNI_METHOD(presentDecoded)(JNIEnv*, jobject, jlong id,
        jlong seq, jint x, jint y, jint w, jint h) {
    auto r = lookup(id);
    return r && x >= 0 && y >= 0 && w > 0 && h > 0 && r->presentDecoded(seq, x, y, w, h);
}
extern "C" JNIEXPORT jboolean JNICALL JNI_METHOD(submitPixels)(JNIEnv* env, jobject, jlong id,
        jobject buffer, jint x, jint y, jint w, jint h, jint desktopW, jint desktopH) {
    if (!buffer || x < 0 || y < 0 || w <= 0 || h <= 0 || desktopW <= 0 || desktopH <= 0)
        return false;
    auto r = lookup(id);
    auto* src = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buffer));
    auto size = env->GetDirectBufferCapacity(buffer);
    return r && src && size > 0 && uint64_t(size) == uint64_t(w)*uint64_t(h)*4 &&
        r->patch(src, x, y, w, h, desktopW, desktopH);
}
extern "C" JNIEXPORT jboolean JNICALL JNI_METHOD(present)(JNIEnv*, jobject, jlong id) {
    auto r = lookup(id);
    return r && r->presentSoftware();
}
