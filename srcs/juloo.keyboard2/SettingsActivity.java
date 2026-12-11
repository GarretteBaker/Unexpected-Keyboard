package juloo.keyboard2;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import juloo.keyboard2.touch.TouchModel;
import juloo.keyboard2.touch.TouchStore;
import android.preference.PreferenceManager;

public class SettingsActivity extends PreferenceActivity
{
  @Override
  public void onCreate(Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    // The preferences can't be read when in direct-boot mode. Avoid crashing
    // and don't allow changing the settings.
    // Run the config migration on this prefs as it might be different from the
    // one used by the keyboard, which have been migrated.
    try
    {
      Config.migrate(getPreferenceManager().getSharedPreferences());
    }
    catch (Exception _e) { fallbackEncrypted(); return; }
    addPreferencesFromResource(R.xml.settings);

    boolean foldableDevice = FoldStateTracker.isFoldableDevice(this);
    findPreference("margin_bottom_portrait_unfolded").setEnabled(foldableDevice);
    findPreference("margin_bottom_landscape_unfolded").setEnabled(foldableDevice);
    findPreference("horizontal_margin_portrait_unfolded").setEnabled(foldableDevice);
    findPreference("horizontal_margin_landscape_unfolded").setEnabled(foldableDevice);
    findPreference("keyboard_height_unfolded").setEnabled(foldableDevice);
    findPreference("keyboard_height_landscape_unfolded").setEnabled(foldableDevice);
    setup_touch_model_reset();
  }

  /** The keyboard service owns the touch model. It is asked to forget it by
      changing a preference that it listens to. */
  void setup_touch_model_reset()
  {
    final Preference p = findPreference("touch_model_reset_button");
    double n = 0;
    TouchModel model = new TouchStore(this).load();
    for (String profile : model.profile_names())
      n += model.profile(profile).count();
    p.setSummary(getString(R.string.pref_touch_model_reset_summary, (int)n));
    p.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener()
    {
      public boolean onPreferenceClick(Preference _p)
      {
        SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
        prefs.edit()
          .putInt("touch_model_reset", prefs.getInt("touch_model_reset", 0) + 1)
          .apply();
        DirectBootAwarePreferences
          .copy_preferences_to_protected_storage(SettingsActivity.this, prefs);
        p.setSummary(R.string.pref_touch_model_reset_done);
        return true;
      }
    });
  }

  void fallbackEncrypted()
  {
    // Can't communicate with the user here.
    finish();
  }

  protected void onStop()
  {
    DirectBootAwarePreferences
      .copy_preferences_to_protected_storage(this,
          getPreferenceManager().getSharedPreferences());
    super.onStop();
  }
}
