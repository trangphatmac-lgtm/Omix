package tritium.rendering;

import org.lwjgl.opengl.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class OpenGlHelper {
    public static int GL_FRAMEBUFFER = GL30.GL_FRAMEBUFFER;
    public static int GL_RENDERBUFFER = GL30.GL_RENDERBUFFER;
    public static int GL_COLOR_ATTACHMENT0 = GL30.GL_COLOR_ATTACHMENT0;
    public static int GL_DEPTH_ATTACHMENT = GL30.GL_DEPTH_ATTACHMENT;
    public static int GL_FRAMEBUFFER_COMPLETE = GL30.GL_FRAMEBUFFER_COMPLETE;
    public static int GL_FB_INCOMPLETE_ATTACHMENT = GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
    public static int GL_FB_INCOMPLETE_MISS_ATTACH = GL30.GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT;
    public static int GL_FB_INCOMPLETE_DRAW_BUFFER = GL30.GL_FRAMEBUFFER_INCOMPLETE_DRAW_BUFFER;
    public static int GL_FB_INCOMPLETE_READ_BUFFER  = GL30.GL_FRAMEBUFFER_INCOMPLETE_READ_BUFFER;

    public static void glBindFramebuffer(int target, int framebufferIn) {
        EXTFramebufferObject.glBindFramebufferEXT(target, framebufferIn);
    }

    public static void glBindRenderbuffer(int target, int renderbuffer) {
        EXTFramebufferObject.glBindRenderbufferEXT(target, renderbuffer);
    }

    public static void glDeleteRenderbuffers(int renderbuffer) {
        EXTFramebufferObject.glDeleteRenderbuffersEXT(renderbuffer);
    }

    public static void glDeleteFramebuffers(int framebufferIn) {
        EXTFramebufferObject.glDeleteFramebuffersEXT(framebufferIn);
    }

    /**
     * Calls the appropriate glGenFramebuffers method and returns the newly created fbo, or returns -1 if not supported.
     */
    public static int glGenFramebuffers() {
        return EXTFramebufferObject.glGenFramebuffersEXT();
    }

    public static int glGenRenderbuffers() {
        return EXTFramebufferObject.glGenRenderbuffersEXT();
    }

    public static void glRenderbufferStorage(int target, int internalFormat, int width, int height) {
        EXTFramebufferObject.glRenderbufferStorageEXT(target, internalFormat, width, height);
    }

    public static void glFramebufferRenderbuffer(int target, int attachment, int renderBufferTarget, int renderBuffer) {
        EXTFramebufferObject.glFramebufferRenderbufferEXT(target, attachment, renderBufferTarget, renderBuffer);
    }

    public static int glCheckFramebufferStatus(int target) {
        return EXTFramebufferObject.glCheckFramebufferStatusEXT(target);
    }

    public static void glFramebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        EXTFramebufferObject.glFramebufferTexture2DEXT(target, attachment, textarget, texture, level);
    }

    public static boolean isFramebufferEnabled() {
        return true;
    }
}
