package org.sawiq.collins.fabric.client.video.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Manages a custom GLSL shader program for GPU-side YUV4:2:0 → RGB conversion.
 *
 * <p>Compiles {@code display_yuv.vsh} / {@code display_yuv.fsh} from the mod's
 * asset directory and caches uniform locations for the MVP matrices and three
 * texture samplers (Y, U, V planes).</p>
 *
 * <p>Uses raw LWJGL calls throughout — MC's {@code GlStateManager} does not
 * expose shader compilation APIs. All methods must be called on the render
 * thread.</p>
 */
public final class YuvShaderProgram {

    private static final int LOG_BUFFER_SIZE = 4096;

    // Vertex layout: pos(3) + uv(2) + color(4) = 9 floats
    static final int STRIDE = 9 * Float.BYTES;
    static final int VERTEX_COUNT = 4; // quad as triangle strip

    private int programId = 0;
    private int vaoId = 0;
    private int vboId = 0;

    // Uniform locations
    private int uModelViewMat = -1;
    private int uProjMat = -1;
    private int uSamplerY = -1;
    private int uSamplerU = -1;
    private int uSamplerV = -1;

    private boolean initialized = false;
    private String initError = null;

    /**
     * Ensures the shader program is compiled and the VAO/VBO are set up.
     * Returns false (and sets initError) if compilation failed.
     */
    public boolean ensureInitialized() {
        if (initialized) return programId > 0;
        if (initError != null) return false;

        try {
            compileProgram();
            setupVaoVbo();
            initialized = true;
            return true;
        } catch (Exception e) {
            initError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            System.err.println("[Collins] YUV shader init failed: " + initError);
            return false;
        }
    }

    public String getInitError() {
        return initError;
    }

    // ==================== Shader compilation ====================

    private void compileProgram() {
        String vshSource = readShaderSource("shaders/core/display_yuv.vsh");
        String fshSource = readShaderSource("shaders/core/display_yuv.fsh");

        int vertexShader = compileStage(GL20.GL_VERTEX_SHADER, vshSource, "display_yuv.vsh");
        int fragmentShader = compileStage(GL20.GL_FRAGMENT_SHADER, fshSource, "display_yuv.fsh");

        try {
            int program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vertexShader);
            GL20.glAttachShader(program, fragmentShader);
            GL20.glLinkProgram(program);

            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer status = stack.mallocInt(1);
                GL20.glGetProgramiv(program, GL20.GL_LINK_STATUS, status);
                if (status.get(0) == 0) {
                    String log = GL20.glGetProgramInfoLog(program, LOG_BUFFER_SIZE);
                    throw new RuntimeException("Shader link failed: " + log);
                }
            }

            programId = program;

            // Cache uniform locations
            uModelViewMat = GL20.glGetUniformLocation(program, "ModelViewMat");
            uProjMat = GL20.glGetUniformLocation(program, "ProjMat");
            uSamplerY = GL20.glGetUniformLocation(program, "SamplerY");
            uSamplerU = GL20.glGetUniformLocation(program, "SamplerU");
            uSamplerV = GL20.glGetUniformLocation(program, "SamplerV");
        } finally {
            GL20.glDeleteShader(vertexShader);
            GL20.glDeleteShader(fragmentShader);
        }
    }

    private int compileStage(int type, String source, String name) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer status = stack.mallocInt(1);
            GL20.glGetShaderiv(shader, GL20.GL_COMPILE_STATUS, status);
            if (status.get(0) == 0) {
                String log = GL20.glGetShaderInfoLog(shader, LOG_BUFFER_SIZE);
                throw new RuntimeException("Shader compile failed (" + name + "): " + log);
            }
        }

        return shader;
    }

    private void setupVaoVbo() {
        // Create VAO
        vaoId = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vaoId);

        // Create VBO with dynamic draw (updated every frame)
        vboId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) VERTEX_COUNT * STRIDE, GL15.GL_DYNAMIC_DRAW);

        // Set up vertex attributes (stored in VAO)
        // location 0: Position (vec3)
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, STRIDE, 0L);

        // location 1: UV (vec2)
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, STRIDE, 3L * Float.BYTES);

        // location 2: Color (vec4)
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_FLOAT, false, STRIDE, 5L * Float.BYTES);

        // Unbind VAO (this also records the VBO binding)
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private String readShaderSource(String path) {
        String fullpath = "/assets/collins/" + path;
        try (InputStream is = getClass().getResourceAsStream(fullpath)) {
            if (is == null) {
                throw new RuntimeException("Shader source not found: " + fullpath);
            }
            return new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to read shader: " + fullpath, e);
        }
    }

    // ==================== Rendering ====================

    /**
     * Activates the YUV shader program. Returns true if the program is ready.
     * After drawing, caller must invoke {@link #stop()}.
     */
    public boolean use() {
        if (!ensureInitialized()) return false;
        GL20.glUseProgram(programId);
        return true;
    }

    /** Restores the vanilla GL program (program 0) and unbinds VAO. */
    public void stop() {
        GL20.glUseProgram(0);
        GL30.glBindVertexArray(0);
    }

    public void setModelViewMatrix(float[] matrix) {
        if (uModelViewMat >= 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer buf = stack.floats(matrix);
                GL20.glUniformMatrix4fv(uModelViewMat, false, buf);
            }
        }
    }

    public void setProjectionMatrix(float[] matrix) {
        if (uProjMat >= 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer buf = stack.floats(matrix);
                GL20.glUniformMatrix4fv(uProjMat, false, buf);
            }
        }
    }

    /**
     * Binds the three YUV plane textures to texture units 0, 1, 2 and
     * sets the corresponding sampler uniforms.
     */
    public void bindYuvTextures(int yTexId, int uTexId, int vTexId) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, yTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, uTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, vTexId);

        if (uSamplerY >= 0) GL20.glUniform1i(uSamplerY, 0);
        if (uSamplerU >= 0) GL20.glUniform1i(uSamplerU, 1);
        if (uSamplerV >= 0) GL20.glUniform1i(uSamplerV, 2);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /**
     * Draws a quad using the provided interleaved vertex data.
     * The buffer must contain 4 vertices × 9 floats (pos.xyz, uv.xy, color.rgba)
     * arranged as a triangle strip.
     */
    public void drawQuad(FloatBuffer vertices) {
        GL30.glBindVertexArray(vaoId);

        // Update VBO with new vertex data
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        vertices.rewind();
        GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, vertices);

        GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, VERTEX_COUNT);

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    public void destroy() {
        if (programId > 0) {
            GL20.glDeleteProgram(programId);
            programId = 0;
        }
        if (vboId > 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        if (vaoId > 0) {
            GL30.glDeleteVertexArrays(vaoId);
            vaoId = 0;
        }
        initialized = false;
        initError = null;
    }
}
