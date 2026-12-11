package juloo.keyboard2.dictation;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import juloo.keyboard2.Logs;
import org.json.JSONException;
import org.json.JSONObject;

/** Voice typing through a dictation server. The microphone is streamed to
    the server over a WebSocket and the server answers with the text.

    The protocol is the [/dictate] endpoint of the vox server:
    - The client sends [{"type": "hello", "token": ...}] and waits for
      [{"type": "ready"}].
    - The client sends the microphone as binary messages: 16 kHz mono 16-bit
      PCM.
    - The server sends [{"type": "partial", "text": ...}] while an utterance
      is being said and [{"type": "final", "text": ...}] when it has ended.
    - The client sends [{"type": "stop"}], the server answers with the last
      [final] if any, then [{"type": "done"}].

    Methods must be called from the main thread and [Callback] is called on
    the main thread. */
public final class Dictation
{
  public static interface Callback
  {
    /** The microphone is on. */
    public void dictation_started();
    /** The utterance being said, replaces the previous partial text. */
    public void dictation_partial(String text);
    /** An utterance has ended. */
    public void dictation_final(String text);
    /** Dictation ended. [error] is [null] unless it ended because of an
        error. Always called once after [start()]. */
    public void dictation_stopped(String error);
  }

  static final int SAMPLE_RATE = 16000;
  /** 100 ms of audio. */
  static final int FRAME_BYTES = SAMPLE_RATE * 2 / 10;
  /** How long the answer to "stop" is waited for. */
  static final long STOP_TIMEOUT_MS = 5000;
  /** In debuggable builds, this file in the private storage of the app is
      sent instead of the microphone if it exists. It allows testing on an
      emulator, which has no voice to record. Raw 16 kHz mono 16-bit PCM. */
  public static final String TEST_AUDIO_FILE = "dictation_test.pcm";

  final Context _context;
  final Handler _handler;
  final Callback _callback;

  /** The current session or [null]. */
  Session _session = null;

  public Dictation(Context ctx, Handler main_handler, Callback cb)
  {
    _context = ctx;
    _handler = main_handler;
    _callback = cb;
  }

  public boolean is_active()
  {
    return _session != null;
  }

  /** Start listening. [dictation_stopped] is called if it fails. */
  public void start(String url, String token)
  {
    if (_session != null)
      return;
    _session = new Session(url, token);
    _session.start();
  }

  /** Stop listening and wait for the end of the text. */
  public void stop()
  {
    if (_session != null)
      _session.request_stop();
  }

  /** Stop immediately. Text that has not arrived yet is lost.
      [dictation_stopped] is still called. */
  public void cancel()
  {
    if (_session != null)
      _session.finish(null);
  }

  final class Session
  {
    final String _url, _token;
    volatile boolean _stop_requested = false;
    volatile boolean _finished = false;
    volatile WebSocketClient _ws = null;
    /** Whether a partial text was received since the last final text. Only
        used on the main thread. */
    boolean _partial_pending = false;

    Session(String url, String token)
    {
      _url = url;
      _token = token;
    }

    void start()
    {
      new Thread(new Runnable() { public void run() { run_session(); } },
          "dictation").start();
    }

    void request_stop()
    {
      if (_stop_requested)
        return;
      _stop_requested = true;
      // Nothing is being said, don't wait for the server.
      if (!_partial_pending)
        finish(null);
      else
        _handler.postDelayed(new Runnable()
            { public void run() { finish(null); } }, STOP_TIMEOUT_MS);
    }

    /** End the session. Can be called several times and from any thread. */
    void finish(final String error)
    {
      if (_finished)
        return;
      _finished = true;
      // Closing writes to the socket, which is not allowed on the main
      // thread.
      final WebSocketClient ws = _ws;
      if (ws != null)
        new Thread(new Runnable() { public void run() { ws.close(); } },
            "dictation-close").start();
      _handler.post(new Runnable()
      {
        public void run()
        {
          if (_session == Session.this)
            _session = null;
          _callback.dictation_stopped(error);
        }
      });
    }

    /** Connect, then send audio from this thread while an other thread
        reads the answers. */
    void run_session()
    {
      try
      {
        final WebSocketClient ws = new WebSocketClient(new URI(_url));
        ws.connect();
        _ws = ws;
        if (_finished)
        {
          ws.close();
          return;
        }
        JSONObject hello = new JSONObject();
        hello.put("type", "hello");
        hello.put("token", _token);
        ws.send_text(hello.toString());
        String first = ws.read();
        if (first == null)
          throw new IOException("Connection closed by the server");
        JSONObject ready = new JSONObject(first);
        if (!"ready".equals(ready.optString("type")))
          throw new IOException(ready.optString("message", "Refused by the server"));
        new Thread(new Runnable() { public void run() { read_answers(ws); } },
            "dictation-read").start();
        send_audio(ws);
      }
      catch (IOException e) { fail(e); }
      catch (URISyntaxException e) { fail(e); }
      catch (JSONException e) { fail(e); }
      catch (SecurityException e) { fail(e); } // Microphone permission
    }

    void fail(Exception e)
    {
      if (_finished)
        return;
      Logs.exn("Dictation failed", e);
      String msg = e.getMessage();
      finish((msg == null) ? e.toString() : msg);
    }

    void send_audio(WebSocketClient ws) throws IOException
    {
      byte[] buf = new byte[FRAME_BYTES];
      File test_audio = new File(_context.getFilesDir(), TEST_AUDIO_FILE);
      boolean debuggable = (_context.getApplicationInfo().flags
          & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
      if (debuggable && test_audio.exists())
      {
        post_started();
        InputStream inp = new FileInputStream(test_audio);
        try
        {
          int n;
          while (!_stop_requested && !_finished && (n = inp.read(buf)) > 0)
          {
            ws.send_binary(buf, 0, n);
            try { Thread.sleep(100); } catch (InterruptedException e) {}
          }
          // Silence, as a microphone would send after the speech.
          java.util.Arrays.fill(buf, (byte)0);
          while (!_stop_requested && !_finished)
          {
            ws.send_binary(buf, 0, buf.length);
            try { Thread.sleep(100); } catch (InterruptedException e) {}
          }
        }
        finally { inp.close(); }
      }
      else
      {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            Math.max(min, FRAME_BYTES * 4));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED)
        {
          rec.release();
          throw new IOException("Can't open the microphone");
        }
        try
        {
          rec.startRecording();
          post_started();
          while (!_stop_requested && !_finished)
          {
            int n = rec.read(buf, 0, buf.length);
            if (n < 0)
              throw new IOException("Microphone error " + n);
            if (n > 0)
              ws.send_binary(buf, 0, n);
          }
        }
        finally
        {
          rec.stop();
          rec.release();
        }
      }
      if (!_finished)
        ws.send_text("{\"type\":\"stop\"}");
    }

    void post_started()
    {
      _handler.post(new Runnable()
      {
        public void run()
        {
          if (!_finished)
            _callback.dictation_started();
        }
      });
    }

    void read_answers(WebSocketClient ws)
    {
      try
      {
        while (true)
        {
          String raw = ws.read();
          if (raw == null)
          {
            if (!_stop_requested)
              throw new IOException("Connection closed by the server");
            finish(null);
            return;
          }
          JSONObject msg = new JSONObject(raw);
          final String type = msg.optString("type");
          final String text = msg.optString("text");
          if (type.equals("done"))
          {
            finish(null);
            return;
          }
          if (type.equals("error"))
            throw new IOException(msg.optString("message", "Server error"));
          if (!type.equals("partial") && !type.equals("final"))
            continue;
          _handler.post(new Runnable()
          {
            public void run()
            {
              if (_finished)
                return;
              if (type.equals("partial"))
              {
                _partial_pending = true;
                _callback.dictation_partial(text);
              }
              else
              {
                _partial_pending = false;
                _callback.dictation_final(text);
                if (_stop_requested)
                  finish(null);
              }
            }
          });
        }
      }
      catch (IOException e) { fail(e); }
      catch (JSONException e) { fail(e); }
    }
  }
}
