package juloo.keyboard2.dictation;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** A small WebSocket client (RFC 6455) on top of [java.net.Socket], enough to
    exchange text and binary messages with one server. The application has no
    network library and this avoids adding one.

    [read()] must be called from a single thread. The [send_*] methods and
    [close()] can be called from any thread.

    No dependency on Android. */
public final class WebSocketClient
{
  static final int CONNECT_TIMEOUT_MS = 8000;
  /** Messages larger than this are refused. */
  static final int MAX_MESSAGE = 1 << 20;

  static final int OP_CONTINUATION = 0, OP_TEXT = 1, OP_BINARY = 2,
               OP_CLOSE = 8, OP_PING = 9, OP_PONG = 10;

  final URI _uri;
  Socket _socket = null;
  DataInputStream _in;
  OutputStream _out;
  final SecureRandom _random = new SecureRandom();
  volatile boolean _closed = false;

  /** [uri] starts with [ws://] or [wss://]. */
  public WebSocketClient(URI uri)
  {
    _uri = uri;
  }

  /** Open the connection. Blocks. */
  public void connect() throws IOException
  {
    boolean tls = "wss".equalsIgnoreCase(_uri.getScheme());
    if (!tls && !"ws".equalsIgnoreCase(_uri.getScheme()))
      throw new IOException("Not a WebSocket address: " + _uri);
    String host = _uri.getHost();
    if (host == null)
      throw new IOException("No host in address: " + _uri);
    int port = (_uri.getPort() != -1) ? _uri.getPort() : (tls ? 443 : 80);
    Socket plain = new Socket();
    plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
    plain.setTcpNoDelay(true);
    if (tls)
    {
      SSLSocket s = (SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault())
        .createSocket(plain, host, port, true);
      s.startHandshake();
      // A bare [SSLSocket] checks the certificate chain but not that the
      // certificate is for this host.
      if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession()))
      {
        s.close();
        throw new IOException("Certificate is not valid for " + host);
      }
      _socket = s;
    }
    else
      _socket = plain;
    _in = new DataInputStream(_socket.getInputStream());
    _out = _socket.getOutputStream();
    handshake(host, port, tls);
  }

  void handshake(String host, int port, boolean tls) throws IOException
  {
    byte[] nonce = new byte[16];
    _random.nextBytes(nonce);
    String key = base64(nonce);
    String path = (_uri.getRawPath() == null || _uri.getRawPath().isEmpty()) ?
      "/" : _uri.getRawPath();
    if (_uri.getRawQuery() != null)
      path += "?" + _uri.getRawQuery();
    boolean default_port = port == (tls ? 443 : 80);
    String req = "GET " + path + " HTTP/1.1\r\n"
      + "Host: " + host + (default_port ? "" : ":" + port) + "\r\n"
      + "Upgrade: websocket\r\n"
      + "Connection: Upgrade\r\n"
      + "Sec-WebSocket-Key: " + key + "\r\n"
      + "Sec-WebSocket-Version: 13\r\n\r\n";
    _out.write(req.getBytes("US-ASCII"));
    _out.flush();
    String status = read_line();
    if (!status.startsWith("HTTP/1.1 101"))
      throw new IOException("WebSocket refused: " + status);
    String accept = null;
    for (String line = read_line(); !line.isEmpty(); line = read_line())
    {
      int colon = line.indexOf(':');
      if (colon > 0 && line.substring(0, colon).trim()
          .equalsIgnoreCase("Sec-WebSocket-Accept"))
        accept = line.substring(colon + 1).trim();
    }
    if (!accept_key(key).equals(accept))
      throw new IOException("WebSocket handshake failed");
  }

  /** The answer expected from the server for a given key. */
  static String accept_key(String key) throws IOException
  {
    try
    {
      MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
      return base64(sha1.digest(
            (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII")));
    }
    catch (NoSuchAlgorithmException e) { throw new IOException(e); }
  }

  String read_line() throws IOException
  {
    StringBuilder b = new StringBuilder();
    while (true)
    {
      int c = _in.read();
      if (c == -1)
        throw new EOFException("Connection closed during the handshake");
      if (c == '\n')
        break;
      if (c != '\r')
        b.append((char)c);
      if (b.length() > 8192)
        throw new IOException("Header line too long");
    }
    return b.toString();
  }

  public void send_text(String text) throws IOException
  {
    byte[] data = text.getBytes("UTF-8");
    send_frame(OP_TEXT, data, 0, data.length);
  }

  public void send_binary(byte[] data, int off, int len) throws IOException
  {
    send_frame(OP_BINARY, data, off, len);
  }

  /** Frames sent by a client are masked. */
  synchronized void send_frame(int opcode, byte[] data, int off, int len)
    throws IOException
  {
    if (_closed)
      throw new IOException("WebSocket is closed");
    ByteArrayOutputStream frame = new ByteArrayOutputStream(len + 14);
    frame.write(0x80 | opcode);
    if (len < 126)
      frame.write(0x80 | len);
    else if (len < 65536)
    {
      frame.write(0x80 | 126);
      frame.write(len >> 8);
      frame.write(len);
    }
    else
    {
      frame.write(0x80 | 127);
      for (int shift = 56; shift >= 0; shift -= 8)
        frame.write((int)(((long)len >> shift) & 0xFF));
    }
    byte[] mask = new byte[4];
    _random.nextBytes(mask);
    frame.write(mask, 0, 4);
    for (int i = 0; i < len; i++)
      frame.write(data[off + i] ^ mask[i & 3]);
    _out.write(frame.toByteArray());
    _out.flush();
  }

  /** Wait for the next text message. Binary messages are skipped and pings
      are answered. Returns [null] when the connection is closed. */
  public String read() throws IOException
  {
    ByteArrayOutputStream message = new ByteArrayOutputStream();
    int message_op = -1;
    while (true)
    {
      int b0, b1;
      try
      {
        b0 = _in.readUnsignedByte();
        b1 = _in.readUnsignedByte();
      }
      catch (EOFException e) { return null; }
      catch (IOException e)
      {
        // The socket was closed by [close()].
        if (_closed)
          return null;
        throw e;
      }
      boolean fin = (b0 & 0x80) != 0;
      int opcode = b0 & 0x0F;
      long len = b1 & 0x7F;
      if (len == 126)
        len = _in.readUnsignedShort();
      else if (len == 127)
        len = _in.readLong();
      if (len < 0 || len + message.size() > MAX_MESSAGE)
        throw new IOException("WebSocket message too large");
      byte[] payload = new byte[(int)len];
      byte[] mask = null;
      if ((b1 & 0x80) != 0)
      {
        mask = new byte[4];
        _in.readFully(mask);
      }
      _in.readFully(payload);
      if (mask != null)
        for (int i = 0; i < payload.length; i++)
          payload[i] ^= mask[i & 3];
      switch (opcode)
      {
        case OP_PING:
          send_frame(OP_PONG, payload, 0, payload.length);
          break;
        case OP_PONG:
          break;
        case OP_CLOSE:
          close();
          return null;
        case OP_TEXT:
        case OP_BINARY:
          message.reset();
          message_op = opcode;
          // Fallthrough
        case OP_CONTINUATION:
          message.write(payload, 0, payload.length);
          if (fin && message_op == OP_TEXT)
            return message.toString("UTF-8");
          if (fin)
            message.reset();
          break;
        default:
          throw new IOException("Unknown WebSocket frame " + opcode);
      }
    }
  }

  /** Close the connection. A blocked [read()] returns [null]. */
  public void close()
  {
    if (_socket == null)
      return;
    synchronized (this)
    {
      if (!_closed)
      {
        try { send_frame(OP_CLOSE, new byte[0], 0, 0); }
        catch (IOException e) {} // Already closed by the other side
      }
      _closed = true;
    }
    try { _socket.close(); }
    catch (IOException e) {}
  }

  static final char[] B64 =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

  /** [android.util.Base64] is not available in unit tests and
      [java.util.Base64] requires API 26. */
  static String base64(byte[] d)
  {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < d.length; i += 3)
    {
      int n = (d[i] & 0xFF) << 16
        | ((i + 1 < d.length) ? (d[i + 1] & 0xFF) << 8 : 0)
        | ((i + 2 < d.length) ? (d[i + 2] & 0xFF) : 0);
      b.append(B64[n >> 18]).append(B64[(n >> 12) & 63]);
      b.append((i + 1 < d.length) ? B64[(n >> 6) & 63] : '=');
      b.append((i + 2 < d.length) ? B64[n & 63] : '=');
    }
    return b.toString();
  }
}
