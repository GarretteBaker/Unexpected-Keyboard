package juloo.keyboard2.touch;

import android.content.Context;
import android.os.Build.VERSION;
import android.os.UserManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import juloo.keyboard2.Logs;
import juloo.keyboard2.Utils;

/** Store the [TouchModel] and the optional touch log on the device. Nothing
    leaves the device.

    The model only contains averages per key and is stored in the device
    protected storage, like the settings, so it is available before the first
    unlock. The touch log contains every key pressed and is stored in the
    credential protected storage. */
public final class TouchStore
{
  static final String MODEL_FILE = "touch_model.tsv";
  public static final String LOG_FILE = "touch_log.tsv";
  /** The log is restarted when it reaches this size. */
  static final long LOG_MAX_BYTES = 8 * 1024 * 1024;

  final Context _context;
  final File _model_file;
  FileOutputStream _log = null;

  public TouchStore(Context ctx)
  {
    _context = ctx;
    Context protected_ctx = (VERSION.SDK_INT >= 24) ?
      ctx.createDeviceProtectedStorageContext() : ctx;
    _model_file = new File(protected_ctx.getFilesDir(), MODEL_FILE);
  }

  public TouchModel load()
  {
    if (!_model_file.exists())
      return new TouchModel();
    try
    {
      FileInputStream inp = new FileInputStream(_model_file);
      byte[] data = Utils.read_all_bytes(inp);
      inp.close();
      return TouchModel.deserialize(new String(data, "UTF-8"));
    }
    catch (IOException e)
    {
      Logs.exn("Failed to read the touch model", e);
      return new TouchModel();
    }
  }

  /** Does nothing if the model has not changed. */
  public void save(TouchModel m)
  {
    if (!m.dirty)
      return;
    try
    {
      File tmp = new File(_model_file.getPath() + ".tmp");
      FileOutputStream out = new FileOutputStream(tmp);
      out.write(m.serialize().getBytes("UTF-8"));
      out.close();
      tmp.renameTo(_model_file);
      m.dirty = false;
    }
    catch (IOException e)
    {
      Logs.exn("Failed to write the touch model", e);
    }
  }

  /** Append a line to the touch log. Columns are: time in milliseconds,
      profile, event, key, x and y of the touch relative to the center of the
      key in key units, x and y of the touch in pixels. Does nothing while the
      device has not been unlocked since boot. */
  public void log(Tap tap, String event, String key)
  {
    if (VERSION.SDK_INT >= 24
        && !((UserManager)_context.getSystemService(Context.USER_SERVICE))
            .isUserUnlocked())
      return;
    try
    {
      if (_log == null)
      {
        File f = new File(_context.getFilesDir(), LOG_FILE);
        _log = new FileOutputStream(f, f.length() < LOG_MAX_BYTES);
      }
      String line;
      if (tap == null)
        line = String.format(Locale.ROOT, "%d\t\t%s\t%s\t\t\t\t\n",
            System.currentTimeMillis(), event, key);
      else
        line = String.format(Locale.ROOT, "%d\t%s\t%s\t%s\t%.3f\t%.3f\t%.1f\t%.1f\n",
            System.currentTimeMillis(), tap.grid.profile, event, key,
            (tap.x - tap.box.cx()) / tap.grid.unit_w,
            (tap.y - tap.box.cy()) / tap.grid.unit_h, tap.x, tap.y);
      _log.write(line.getBytes("UTF-8"));
    }
    catch (IOException e)
    {
      Logs.exn("Failed to write the touch log", e);
    }
  }

  public void close_log()
  {
    if (_log == null)
      return;
    try { _log.close(); } catch (IOException e) {}
    _log = null;
  }

  public void delete_log()
  {
    close_log();
    new File(_context.getFilesDir(), LOG_FILE).delete();
  }
}
