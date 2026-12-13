package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.systems.RenderSystem;
import de.balto.laserexcavator.LaserExcavator;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL;
import org.joml.Matrix4f;
import java.lang.reflect.Method;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.opengl.GL33C.*;

public final class ExcavatorGpuBackend {
    static final int LINES = GL_LINES, TRIANGLES = GL_TRIANGLES;
    private static final int MAX_BINDINGS = 8;
    private static final Pattern IMPORT = Pattern.compile("(?m)^\\s*#moj_import <laserexcavator:([^>]+)>\\s*$");
    private static final Encoder ENCODER = new Encoder();
    private static final ArrayList<Program> PROGRAMS = new ArrayList<>();
    private static boolean initialized, available;
    private static int vao;
    private static boolean samplerObjects;
    private static final IrisAccess IRIS = IrisAccess.create();
    private static RenderLevelStageEvent deferredEvent;
    private static final Matrix4f MODEL_VIEW = new Matrix4f();
    private static final float[] FOG_COLOR = new float[4];
    private static float fogStart, fogEnd;
    private static int fogShape;
    private static Boolean lastDeferred;

    private record IrisAccess(Object api, Method active, Method shadow) {
        static IrisAccess create() {
            try {
                Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                return new IrisAccess(type.getMethod("getInstance").invoke(null),
                        type.getMethod("isShaderPackInUse"), type.getMethod("isRenderingShadowPass"));
            } catch (ReflectiveOperationException | LinkageError e) {
                return new IrisAccess(null, null, null);
            }
        }

        boolean query(Method method) {
            if (api == null) return false;
            try {
                return (boolean) method.invoke(api);
            } catch (ReflectiveOperationException e) {
                return false;
            }
        }
    }

    private ExcavatorGpuBackend() {}

    public static boolean available() {
        if (initialized) return available;
        if (!RenderSystem.isOnRenderThread()) return false;
        initialized = true;
        try {
            samplerObjects = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;
            int blockSize = glGetInteger(GL_MAX_UNIFORM_BLOCK_SIZE);
            int bindings = glGetInteger(GL_MAX_UNIFORM_BUFFER_BINDINGS);
            LaserExcavator.LOGGER.info("GPU rendering: OpenGL={}, UniformBlockSize={}, UniformBindings={}", glGetString(GL_VERSION), blockSize, bindings);
            if (!GL.getCapabilities().OpenGL32 || blockSize < 16384 || bindings < MAX_BINDINGS) return false;
            boolean large = blockSize >= 65536;
            ExcavatorGpuForceFieldRenderer.initializePrograms(large);
            ExcavatorGpuLaserRenderer.initializePrograms(large);
            ExcavatorGpuTransportRenderer.initializePrograms(large);
            vao = glGenVertexArrays();
            available = true;
        } catch (RuntimeException e) {
            disable(e);
        }
        return available;
    }

    public static void disable(RuntimeException e) {
        LaserExcavator.LOGGER.error("Laser Excavator GPU rendering disabled; using Legacy", e);
        available = false;
        initialized = true;
        clear();
        for (Program program : PROGRAMS) program.close();
        PROGRAMS.clear();
        if (vao != 0) glDeleteVertexArrays(vao);
        vao = 0;
    }

    public static void clear() {
        deferredEvent = null;
        ExcavatorGpuForceFieldRenderer.reset(null);
        ExcavatorGpuLaserRenderer.reset(null);
        ExcavatorGpuTransportRenderer.reset(null);
    }

    public static void flush(RenderLevelStageEvent event) {
        if (!initialized || !available) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            if (IRIS.query(IRIS.shadow())) return;
            MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            fogStart = RenderSystem.getShaderFogStart();
            fogEnd = RenderSystem.getShaderFogEnd();
            fogShape = RenderSystem.getShaderFogShape().ordinal();
            System.arraycopy(RenderSystem.getShaderFogColor(), 0, FOG_COLOR, 0, 4);
            boolean defer = IRIS.query(IRIS.active());
            if (lastDeferred == null || lastDeferred != defer) {
                LaserExcavator.LOGGER.info("GPU rendering: shader pack active={}, stage={}", defer,
                        defer ? "AFTER_LEVEL" : "AFTER_BLOCK_ENTITIES");
                lastDeferred = defer;
            }
            deferredEvent = defer ? event : null;
            if (defer) return;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (deferredEvent == null) return;
            event = deferredEvent;
            deferredEvent = null;
        } else return;
        try {
            ExcavatorGpuForceFieldRenderer.flush(event);
            ExcavatorGpuLaserRenderer.flush(event);
            ExcavatorGpuTransportRenderer.flush(event);
        } catch (RuntimeException e) {
            disable(e);
        }
    }

    static Encoder encoder() { return ENCODER; }

    static int lightmap() {
        int previous = RenderSystem.getShaderTexture(2);
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
        int texture = RenderSystem.getShaderTexture(2);
        RenderSystem.setShaderTexture(2, previous);
        return texture;
    }

    private static String source(String path) {
        try (InputStream stream = ExcavatorGpuBackend.class.getResourceAsStream("/assets/laserexcavator/shaders/" + path)) {
            if (stream == null) throw new IllegalStateException("Missing shader " + path);
            String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            Matcher matcher = IMPORT.matcher(text);
            return matcher.replaceAll(match -> Matcher.quoteReplacement(source("include/" + match.group(1))));
        } catch (IOException e) {
            throw new IllegalStateException(path, e);
        }
    }

    private static int compile(String path, int type) {
        int shader = glCreateShader(type);
        try {
            glShaderSource(shader, source(path));
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE)
                throw new IllegalStateException(path + ": " + glGetShaderInfoLog(shader));
            return shader;
        } catch (RuntimeException e) {
            glDeleteShader(shader);
            throw e;
        }
    }

    static final class Program {
        private final String vertex, fragment;
        final int mode;
        private final Map<String, Integer> blocks = new HashMap<>();
        private final Map<String, Integer> uniforms = new HashMap<>();
        private int id;

        Program(String vertex, String fragment, int mode) {
            this.vertex = vertex;
            this.fragment = fragment;
            this.mode = mode;
        }

        void initialize() {
            if (id != 0) return;
            int v = 0, f = 0;
            try {
                v = compile("core/" + vertex + ".vsh", GL_VERTEX_SHADER);
                f = compile("core/" + fragment + ".fsh", GL_FRAGMENT_SHADER);
                id = glCreateProgram();
                glAttachShader(id, v);
                glAttachShader(id, f);
                glBindAttribLocation(id, 0, "Position");
                glBindFragDataLocation(id, 0, "fragColor");
                glLinkProgram(id);
                if (glGetProgrami(id, GL_LINK_STATUS) == GL_FALSE)
                    throw new IllegalStateException(vertex + ": " + glGetProgramInfoLog(id));
                PROGRAMS.add(this);
            } catch (RuntimeException e) {
                close();
                throw e;
            } finally {
                if (v != 0) glDeleteShader(v);
                if (f != 0) glDeleteShader(f);
            }
        }

        int uniform(String name) { return uniforms.computeIfAbsent(name, n -> glGetUniformLocation(id, n)); }

        int block(String name) {
            return blocks.computeIfAbsent(name, n -> {
                int index = glGetUniformBlockIndex(id, n);
                if (index == GL_INVALID_INDEX) return -1;
                int binding = (int) blocks.values().stream().filter(i -> i >= 0).count();
                if (binding >= MAX_BINDINGS) throw new IllegalStateException("Too many uniform blocks");
                glUniformBlockBinding(id, index, binding);
                return binding;
            });
        }

        void close() {
            if (id != 0) glDeleteProgram(id);
            id = 0;
            blocks.clear();
            uniforms.clear();
        }
    }

    static final class Buffer implements AutoCloseable {
        static final int USAGE_VERTEX = 1, USAGE_INDEX = 2, USAGE_UNIFORM = 4, USAGE_COPY_DST = 8;
        private int id;
        private final int size;

        Buffer(int usage, long size, ByteBuffer initial) {
            this.size = Math.toIntExact(size);
            int previous = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            id = glGenBuffers();
            try {
                glBindBuffer(GL_ARRAY_BUFFER, id);
                int hint = (usage & USAGE_COPY_DST) != 0 ? GL_DYNAMIC_DRAW : GL_STATIC_DRAW;
                if (initial == null) glBufferData(GL_ARRAY_BUFFER, size, hint);
                else glBufferData(GL_ARRAY_BUFFER, initial, hint);
            } finally {
                glBindBuffer(GL_ARRAY_BUFFER, previous);
            }
        }

        boolean isClosed() { return id == 0; }
        Slice slice() { return slice(0, size); }
        Slice slice(int offset, int length) {
            if (isClosed() || offset < 0 || length < 0 || offset > size - length)
                throw new IllegalArgumentException("Invalid GPU buffer slice");
            return new Slice(this, offset, length);
        }
        @Override public void close() {
            if (id != 0) glDeleteBuffers(id);
            id = 0;
        }
    }

    record Slice(Buffer buffer, int offset, int length) {}

    static final class Encoder {
        Buffer createBuffer(Supplier<String> label, int usage, long size) { return new Buffer(usage, size, null); }
        Buffer createBuffer(Supplier<String> label, int usage, ByteBuffer data) { return new Buffer(usage, data.remaining(), data); }
        void writeToBuffer(Slice slice, ByteBuffer data) {
            if (data.remaining() != slice.length()) throw new IllegalArgumentException("GPU upload length mismatch");
            int previous = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            try {
                glBindBuffer(GL_ARRAY_BUFFER, slice.buffer().id);
                glBufferSubData(GL_ARRAY_BUFFER, slice.offset(), data);
            } finally {
                glBindBuffer(GL_ARRAY_BUFFER, previous);
            }
        }
        Pass createRenderPass(RenderLevelStageEvent event) { return new Pass(event); }
    }

    static final class Pass implements AutoCloseable {
        private final RenderLevelStageEvent event;
        private final int previousFramebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        private final int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
        private final int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        private final int previousArray = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        private final int previousUniform = glGetInteger(GL_UNIFORM_BUFFER_BINDING);
        private final int previousTexture = glGetInteger(GL_ACTIVE_TEXTURE);
        private final int previousDepthFunc = glGetInteger(GL_DEPTH_FUNC);
        private final boolean depthTest = glIsEnabled(GL_DEPTH_TEST), blend = glIsEnabledi(GL_BLEND, 0), cull = glIsEnabled(GL_CULL_FACE);
        private final boolean scissor = glIsEnabled(GL_SCISSOR_TEST), stencil = glIsEnabled(GL_STENCIL_TEST);
        private final boolean[] colorMask = new boolean[4];
        private final int[] viewport = new int[4];
        private final int previousTargetDrawBuffer;
        private final boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
        private final float lineWidth = glGetFloat(GL_LINE_WIDTH);
        private final int[] textures = new int[3], samplers = new int[3], uniformBuffers = new int[MAX_BINDINGS];
        private final long[] uniformOffsets = new long[MAX_BINDINGS], uniformSizes = new long[MAX_BINDINGS];
        private Program program;

        Pass(RenderLevelStageEvent event) {
            this.event = event;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer mask = stack.malloc(4);
                glGetBooleanv(GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < 4; i++) colorMask[i] = mask.get(i) != 0;
                glGetIntegerv(GL_VIEWPORT, viewport);
            }
            var target = Minecraft.getInstance().getMainRenderTarget();
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target.frameBufferId);
            previousTargetDrawBuffer = glGetInteger(GL_DRAW_BUFFER0);
            glDrawBuffer(GL_COLOR_ATTACHMENT0);
            glViewport(0, 0, target.viewWidth, target.viewHeight);
            glColorMaski(0, true, true, true, true);
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_STENCIL_TEST);
            for (int i = 0; i < MAX_BINDINGS; i++) {
                uniformBuffers[i] = glGetIntegeri(GL_UNIFORM_BUFFER_BINDING, i);
                uniformOffsets[i] = glGetInteger64i(GL_UNIFORM_BUFFER_START, i);
                uniformSizes[i] = glGetInteger64i(GL_UNIFORM_BUFFER_SIZE, i);
            }
            for (int i = 0; i < 3; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                textures[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
                if (samplerObjects) samplers[i] = glGetIntegeri(GL_SAMPLER_BINDING, i);
            }
            glActiveTexture(previousTexture);
            glBindVertexArray(vao);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(true);
            glDisablei(GL_BLEND, 0);
            glDisable(GL_CULL_FACE);
            glLineWidth(1F);
        }

        void setPipeline(Program next) {
            program = next;
            glUseProgram(program.id);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                glUniformMatrix4fv(program.uniform("ProjMat"), false, event.getProjectionMatrix().get(stack.mallocFloat(16)));
                glUniformMatrix4fv(program.uniform("ModelViewMat"), false, MODEL_VIEW.get(stack.mallocFloat(16)));
            }
            glUniform4f(program.uniform("ColorModulator"), 1F, 1F, 1F, 1F);
            glUniform1f(program.uniform("FogStart"), fogStart);
            glUniform1f(program.uniform("FogEnd"), fogEnd);
            glUniform1i(program.uniform("FogShape"), fogShape);
            glUniform4f(program.uniform("FogColor"), FOG_COLOR[0], FOG_COLOR[1], FOG_COLOR[2], FOG_COLOR[3]);
        }

        void setUniform(String name, Buffer buffer) {
            int binding = program.block(name);
            if (binding >= 0) glBindBufferBase(GL_UNIFORM_BUFFER, binding, buffer.id);
        }

        void bindTexture(String name, int texture) {
            int unit = name.charAt(name.length() - 1) - '0';
            glActiveTexture(GL_TEXTURE0 + unit);
            glBindTexture(GL_TEXTURE_2D, texture);
            if (samplerObjects) glBindSampler(unit, 0);
            glUniform1i(program.uniform(name), unit);
        }

        void setVertexBuffer(int slot, Buffer buffer) {
            glBindBuffer(GL_ARRAY_BUFFER, buffer.id);
            glEnableVertexAttribArray(0);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);
        }

        void setIndexBuffer(Buffer buffer) { glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffer.id); }
        void drawIndexed(int count, int instances) { glDrawElementsInstanced(program.mode, count, GL_UNSIGNED_SHORT, 0L, instances); }

        @Override public void close() {
            for (int i = 0; i < MAX_BINDINGS; i++) {
                if (uniformBuffers[i] != 0 && uniformSizes[i] > 0)
                    glBindBufferRange(GL_UNIFORM_BUFFER, i, uniformBuffers[i], uniformOffsets[i], uniformSizes[i]);
                else glBindBufferBase(GL_UNIFORM_BUFFER, i, uniformBuffers[i]);
            }
            glBindBuffer(GL_UNIFORM_BUFFER, previousUniform);
            for (int i = 0; i < 3; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                glBindTexture(GL_TEXTURE_2D, textures[i]);
                if (samplerObjects) glBindSampler(i, samplers[i]);
            }
            glActiveTexture(previousTexture);
            glBindVertexArray(previousVao);
            glBindBuffer(GL_ARRAY_BUFFER, previousArray);
            glUseProgram(previousProgram);
            glDepthFunc(previousDepthFunc);
            glDepthMask(depthMask);
            glLineWidth(lineWidth);
            restore(GL_DEPTH_TEST, depthTest);
            if (blend) glEnablei(GL_BLEND, 0); else glDisablei(GL_BLEND, 0);
            restore(GL_CULL_FACE, cull);
            restore(GL_SCISSOR_TEST, scissor);
            restore(GL_STENCIL_TEST, stencil);
            glColorMaski(0, colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            glDrawBuffer(previousTargetDrawBuffer);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousFramebuffer);
            glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        }

        private static void restore(int capability, boolean enabled) {
            if (enabled) glEnable(capability); else glDisable(capability);
        }
    }
}
