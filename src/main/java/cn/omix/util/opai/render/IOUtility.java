package cn.omix.util.opai.render;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

import static org.lwjgl.BufferUtils.createByteBuffer;

public final class IOUtility {

   private IOUtility() {
   }

   public static ByteBuffer ioResourceToByteBuffer(InputStream inputStream, int bufferSize) {
      if (inputStream == null) {
         throw new IllegalArgumentException("InputStream cannot be null");
      }
      try {
         byte[] bytes = inputStream.readAllBytes();
         ByteBuffer buffer = createByteBuffer(bytes.length);
         buffer.put(bytes);
         buffer.flip();
         return buffer;
      } catch (IOException e) {
         e.printStackTrace();
         return null;
      }
   }
}
