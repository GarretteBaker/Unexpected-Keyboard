package juloo.keyboard2.dictation;

import android.Manifest;
import android.app.Activity;
import android.os.Build.VERSION;
import android.os.Bundle;

/** An input method can't ask for a permission. This invisible activity asks
    for the microphone and closes. */
public class MicrophonePermissionActivity extends Activity
{
  @Override
  public void onCreate(Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    if (VERSION.SDK_INT >= 23)
      requestPermissions(new String[]{ Manifest.permission.RECORD_AUDIO }, 1);
    else
      finish();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] perms, int[] results)
  {
    finish();
  }
}
