package juloo.keyboard2.dictation;

import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import org.junit.Test;
import static org.junit.Assert.*;

public class WebSocketClientTest
{
  @Test
  public void accept_key()
  {
    // Example of RFC 6455, section 1.3
    try
    {
      assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
          WebSocketClient.accept_key("dGhlIHNhbXBsZSBub25jZQ=="));
    }
    catch (Exception e) { throw new RuntimeException(e); }
    assertEquals("TWFu", WebSocketClient.base64("Man".getBytes()));
    assertEquals("TWE=", WebSocketClient.base64("Ma".getBytes()));
    assertEquals("TQ==", WebSocketClient.base64("M".getBytes()));
  }

  /** What a server received and how it answers. */
  static final class Server extends Thread
  {
    final ServerSocket socket;
    final ArrayList<String> requests = new ArrayList<String>();
    final ArrayList<byte[]> frames = new ArrayList<byte[]>();
    final ArrayList<Integer> opcodes = new ArrayList<Integer>();
    Exception failure = null;

    Server() throws Exception
    {
      socket = new ServerSocket(0);
      start();
    }

    @Override
    public void run()
    {
      try
      {
        Socket s = socket.accept();
        DataInputStream in = new DataInputStream(s.getInputStream());
        OutputStream out = s.getOutputStream();
        String key = null;
        while (true)
        {
          StringBuilder line = new StringBuilder();
          for (int c = in.read(); c != '\n'; c = in.read())
            if (c != '\r')
              line.append((char)c);
          if (line.length() == 0)
            break;
          requests.add(line.toString());
          if (line.toString().startsWith("Sec-WebSocket-Key: "))
            key = line.substring(19);
        }
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
              + "Connection: Upgrade\r\nSec-WebSocket-Accept: "
              + WebSocketClient.accept_key(key) + "\r\n\r\n").getBytes("US-ASCII"));
        // A ping, a text message in two fragments, a binary message and a
        // text message with a 16-bit length.
        out.write(new byte[]{ (byte)0x89, 2, 'h', 'i' });
        out.write(new byte[]{ 0x01, 3, 'o', 'n', 'e' });
        out.write(new byte[]{ (byte)0x80, 4, ' ', 't', 'w', 'o' });
        out.write(new byte[]{ (byte)0x82, 2, 1, 2 });
        byte[] big = new byte[300];
        java.util.Arrays.fill(big, (byte)'x');
        out.write(new byte[]{ (byte)0x81, 126, 1, 44 });
        out.write(big);
        out.flush();
        // Read frames from the client until it closes.
        while (true)
        {
          int b0 = in.readUnsignedByte(), b1 = in.readUnsignedByte();
          assertTrue("client frames must be masked", (b1 & 0x80) != 0);
          int len = b1 & 0x7F;
          if (len == 126)
            len = in.readUnsignedShort();
          byte[] mask = new byte[4], payload = new byte[len];
          in.readFully(mask);
          in.readFully(payload);
          for (int i = 0; i < len; i++)
            payload[i] ^= mask[i & 3];
          opcodes.add(b0 & 0x0F);
          frames.add(payload);
          if ((b0 & 0x0F) == 8)
            break;
        }
        s.close();
      }
      catch (Exception e) { failure = e; }
    }
  }

  @Test
  public void messages() throws Exception
  {
    Server server = new Server();
    WebSocketClient c = new WebSocketClient(
        new URI("ws://127.0.0.1:" + server.socket.getLocalPort() + "/dictate?x=1"));
    c.connect();
    assertEquals("one two", c.read());
    assertEquals(300, c.read().length());
    c.send_text("{\"type\":\"hello\"}");
    byte[] audio = new byte[3200];
    audio[5] = 42;
    c.send_binary(audio, 0, audio.length);
    c.close();
    server.join(5000);
    if (server.failure != null)
      throw server.failure;
    assertEquals("GET /dictate?x=1 HTTP/1.1", server.requests.get(0));
    assertTrue(server.requests.contains(
          "Host: 127.0.0.1:" + server.socket.getLocalPort()));
    // The answer to the ping, the two messages and the close.
    assertEquals(java.util.Arrays.asList(10, 1, 2, 8), server.opcodes);
    assertEquals("hi", new String(server.frames.get(0)));
    assertEquals("{\"type\":\"hello\"}", new String(server.frames.get(1)));
    assertEquals(3200, server.frames.get(2).length);
    assertEquals(42, server.frames.get(2)[5]);
    assertNull(c.read());
  }
}
