package cn.omix.util.render;

import org.lwjgl.opengl.ARBDrawBuffersBlend;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL40;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL33.*;

/** Fullscreen triangle shaders and scoped OpenGL state for post-processing. */
public final class GlFullscreenPass implements AutoCloseable {
   private static final String VERTEX = """
      #version 330 core
      out vec2 uv;
      void main() {
         vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
         uv = p;
         gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
      }
      """;
   public static int program(String fragment) {
      return program(VERTEX, fragment);
   }

   public static int program(String vertexSource, String fragment) {
      int vertex = shader(GL_VERTEX_SHADER, vertexSource);
      int pixel = 0;
      int program = 0;
      try {
         pixel = shader(GL_FRAGMENT_SHADER, fragment);
         program = glCreateProgram();
         glAttachShader(program, vertex);
         glAttachShader(program, pixel);
         glLinkProgram(program);
         if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
            throw new IllegalStateException("Fullscreen link: " + glGetProgramInfoLog(program));
         }
         return program;
      } catch (RuntimeException failure) {
         if (program != 0) glDeleteProgram(program);
         throw failure;
      } finally {
         glDeleteShader(vertex);
         if (pixel != 0) glDeleteShader(pixel);
      }
   }

   private static int shader(int type, String source) {
      int shader = glCreateShader(type);
      glShaderSource(shader, source);
      glCompileShader(shader);
      if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
         String log = glGetShaderInfoLog(shader);
         glDeleteShader(shader);
         throw new IllegalStateException("Fullscreen shader: " + log);
      }
      return shader;
   }

   public void configure(int vao) {
      glActiveTexture(GL_TEXTURE0);
      glBindSampler(0, 0);
      glBindVertexArray(vao);
      glDisable(GL_DEPTH_TEST);
      glDisable(GL_STENCIL_TEST);
      glDisable(GL_SCISSOR_TEST);
      glDisable(GL_CULL_FACE);
      glDisable(GL_COLOR_LOGIC_OP);
      glDisable(GL_POLYGON_OFFSET_FILL);
      glDisablei(GL_BLEND, 0);
      glDepthMask(false);
      glColorMaski(0, true, true, true, true);
      glPolygonMode(GL_FRONT_AND_BACK, GL_FILL);
   }

   /** Leave other draw buffers alone when a shader pack uses independent blending. */
   public void enableBlend(int src, int dst, int srcAlpha, int dstAlpha) {
      glEnablei(GL_BLEND, 0);
      setBlend(src, dst, srcAlpha, dstAlpha, GL_FUNC_ADD, GL_FUNC_ADD);
   }

   private static void setBlend(int src, int dst, int srcAlpha, int dstAlpha, int rgbEquation, int alphaEquation) {
      var caps = GL.getCapabilities();
      if (caps.OpenGL40) {
         GL40.glBlendFuncSeparatei(0, src, dst, srcAlpha, dstAlpha);
         GL40.glBlendEquationSeparatei(0, rgbEquation, alphaEquation);
      } else if (caps.GL_ARB_draw_buffers_blend) {
         ARBDrawBuffersBlend.glBlendFuncSeparateiARB(0, src, dst, srcAlpha, dstAlpha);
         ARBDrawBuffersBlend.glBlendEquationSeparateiARB(0, rgbEquation, alphaEquation);
      } else {
         glBlendFuncSeparate(src, dst, srcAlpha, dstAlpha);
         glBlendEquationSeparate(rgbEquation, alphaEquation);
      }
   }

   private final int drawFramebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
   private final int readFramebuffer = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
   private final int program = glGetInteger(GL_CURRENT_PROGRAM);
   private final int vertexArray = glGetInteger(GL_VERTEX_ARRAY_BINDING);
   private final int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
   private final int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
   private final int[] textures;
   private final int[] samplers;
   private final int[] viewport = new int[4];
   private final int[] scissor = new int[4];
   private final int[] polygonMode = new int[2];
   private final int[] blendFunction = {glGetInteger(GL_BLEND_SRC_RGB), glGetInteger(GL_BLEND_DST_RGB),
      glGetInteger(GL_BLEND_SRC_ALPHA), glGetInteger(GL_BLEND_DST_ALPHA)};
   private final int[] blendEquation = {glGetInteger(GL_BLEND_EQUATION_RGB), glGetInteger(GL_BLEND_EQUATION_ALPHA)};
   private final int[] colorMask = new int[4];
   private final boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
   private final boolean blend = glIsEnabledi(GL_BLEND, 0);
   private final int[] capabilities = {GL_DEPTH_TEST, GL_STENCIL_TEST, GL_SCISSOR_TEST, GL_CULL_FACE,
      GL_COLOR_LOGIC_OP, GL_POLYGON_OFFSET_FILL};
   private final boolean[] enabled = new boolean[capabilities.length];

   public int drawFramebuffer() { return drawFramebuffer; }

   public GlFullscreenPass() {
      this(1);
   }

   public GlFullscreenPass(int textureUnits) {
      textures = new int[textureUnits];
      samplers = new int[textureUnits];
      for (int i = textureUnits - 1; i >= 0; i--) {
         glActiveTexture(GL_TEXTURE0 + i);
         textures[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
         samplers[i] = glGetInteger(GL_SAMPLER_BINDING);
      }
      glGetIntegerv(GL_VIEWPORT, this.viewport);
      glGetIntegerv(GL_SCISSOR_BOX, this.scissor);
      glGetIntegerv(GL_POLYGON_MODE, this.polygonMode);
      glGetIntegerv(GL_COLOR_WRITEMASK, this.colorMask);
      for (int i = 0; i < this.capabilities.length; i++) this.enabled[i] = glIsEnabled(this.capabilities[i]);
   }

   @Override
   public void close() {
      glBindFramebuffer(GL_DRAW_FRAMEBUFFER, this.drawFramebuffer);
      glBindFramebuffer(GL_READ_FRAMEBUFFER, this.readFramebuffer);
      glUseProgram(this.program);
      glBindVertexArray(this.vertexArray);
      glBindBuffer(GL_PIXEL_UNPACK_BUFFER, this.unpackBuffer);
      for (int i = 0; i < textures.length; i++) {
         glActiveTexture(GL_TEXTURE0 + i);
         glBindTexture(GL_TEXTURE_2D, textures[i]);
         glBindSampler(i, samplers[i]);
      }
      glActiveTexture(this.activeTexture);
      glViewport(this.viewport[0], this.viewport[1], this.viewport[2], this.viewport[3]);
      glScissor(this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]);
      glPolygonMode(GL_FRONT_AND_BACK, this.polygonMode[0]);
      setBlend(blendFunction[0], blendFunction[1], blendFunction[2], blendFunction[3], blendEquation[0], blendEquation[1]);
      if (blend) glEnablei(GL_BLEND, 0); else glDisablei(GL_BLEND, 0);
      glDepthMask(this.depthMask);
      glColorMaski(0, colorMask[0] != 0, colorMask[1] != 0, colorMask[2] != 0, colorMask[3] != 0);
      for (int i = 0; i < this.capabilities.length; i++) {
         if (this.enabled[i]) glEnable(this.capabilities[i]); else glDisable(this.capabilities[i]);
      }
   }
}
