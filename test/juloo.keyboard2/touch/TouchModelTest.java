package juloo.keyboard2.touch;

import java.util.ArrayList;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class TouchModelTest
{
  static final float W = 100f, H = 150f;

  /** QWERTY letters over a space bar. The second row is shifted by half a
      key, leaving a gap on its left. */
  public static KeyGrid qwerty()
  {
    ArrayList<KeyGrid.Box> boxes = new ArrayList<KeyGrid.Box>();
    String[] rows = { "qwertyuiop", "asdfghjkl", "zxcvbnm" };
    float[] shift = { 0f, 0.5f, 1.5f };
    for (int r = 0; r < rows.length; r++)
      for (int i = 0; i < rows[r].length(); i++)
      {
        float l = (shift[r] + i) * W;
        boxes.add(new KeyGrid.Box(l, r * H, l + W, (r + 1) * H,
              rows[r].charAt(i), "" + rows[r].charAt(i)));
      }
    boxes.add(new KeyGrid.Box(2 * W, 3 * H, 8 * W, 4 * H, 0, "space"));
    return new KeyGrid(boxes, W, H, "test");
  }

  static String key(KeyGrid.Box b) { return (b == null) ? null : (String)b.key; }

  @Test
  public void snapping()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    // Inside a key
    assertEquals("q", key(m.resolve(g, 50, 75, false, null)));
    // Gap on the left of 'a'
    assertNull(g.at(20, 225));
    assertEquals("a", key(m.resolve(g, 20, 225, false, null)));
    // Right of 'm', closer to 'm' than to 'l'
    assertEquals("m", key(m.resolve(g, 870, 400, false, null)));
    // Too far from everything
    assertNull(m.resolve(g, 50, 4 * H + 2 * H, false, null));
  }

  @Test
  public void offsets_move_keys()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    // The user touches 0.3 rows too low.
    for (int i = 0; i < 400; i++)
      for (char c = 'a'; c <= 'z'; c++)
      {
        KeyGrid.Box b = g.for_letter(c);
        m.observe(g, c, b.cx(), b.cy() + 0.3f * H, 1.);
      }
    TouchModel.Profile p = m.profile("test");
    assertEquals(0.3, p.dy('e'), 0.02);
    assertEquals(0.0, p.dx('e'), 0.02);
    // A touch in the upper part of 'd' is now for 'e'.
    KeyGrid.Box d = g.for_letter('d');
    assertEquals("d", key(m.resolve(g, d.cx(), d.top + 0.1f * H, false, null)));
    assertEquals("e", key(m.resolve(g, g.for_letter('e').cx(), d.top + 0.1f * H, true, null)));
    // The top of the space bar is now for the bottom row.
    KeyGrid.Box v = g.for_letter('v');
    assertEquals("space", key(m.resolve(g, v.cx(), v.bottom + 0.1f * H, false, null)));
    assertEquals("v", key(m.resolve(g, v.cx(), v.bottom + 0.1f * H, true, null)));
    // The lower part of the space bar is not affected.
    assertEquals("space", key(m.resolve(g, v.cx(), v.bottom + 0.6f * H, true, null)));
  }

  /** Simulate a user with a constant bias and Gaussian noise. Each touch is
      labelled with the key it was resolved to, which is what happens when the
      user doesn't correct anything. The learned offset must approach the true
      bias, not stay near zero. */
  @Test
  public void self_labelled_touches_converge()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    Random rnd = new Random(1);
    double bias_x = 0.15, bias_y = 0.25, sigma = 0.22;
    String letters = "etaoinshrdlucmfwypvbgkqjxz";
    int errors_hard = 0, errors_model = 0;
    int n = 20000;
    for (int i = 0; i < n; i++)
    {
      char c = letters.charAt(rnd.nextInt(letters.length()));
      KeyGrid.Box b = g.for_letter(c);
      float x = b.cx() + (float)((bias_x + sigma * rnd.nextGaussian()) * W);
      float y = b.cy() + (float)((bias_y + sigma * rnd.nextGaussian()) * H);
      KeyGrid.Box r = m.resolve(g, x, y, true, null);
      if (i >= n - 5000)
      {
        KeyGrid.Box hard = m.resolve(g, x, y, false, null);
        if (hard == null || hard.letter != c) errors_hard++;
        if (r == null || r.letter != c) errors_model++;
      }
      if (r != null && r.letter != 0)
        m.observe(g, r.letter, x, y, 1.);
    }
    TouchModel.Profile p = m.profile("test");
    assertEquals(bias_x, p.dx('g'), 0.05);
    assertEquals(bias_y, p.dy('g'), 0.05);
    // With this bias and noise, fixed key limits give about 17% of wrong
    // keys and moved limits about 5%.
    assertTrue("errors " + errors_hard + " -> " + errors_model,
        errors_model < errors_hard * 0.5);
  }

  @Test
  public void prior_is_bounded()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    TouchModel.LetterPrior only_w = new TouchModel.LetterPrior()
    {
      public double logp(int letter) { return (letter == 'w') ? 0. : -50.; }
    };
    KeyGrid.Box q = g.for_letter('q');
    // Near the limit between 'q' and 'w', the likely letter wins.
    assertEquals("q", key(m.resolve(g, q.right - 0.1f * W, q.cy(), false, null)));
    assertEquals("w", key(m.resolve(g, q.right - 0.1f * W, q.cy(), false, only_w)));
    // The center of a key always types that key.
    assertEquals("q", key(m.resolve(g, q.cx(), q.cy(), false, only_w)));
    assertEquals("q", key(m.resolve(g, q.cx() + 0.25f * W, q.cy(), false, only_w)));
  }

  @Test
  public void serialization()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    KeyGrid.Box b = g.for_letter('k');
    for (int i = 0; i < 50; i++)
      m.observe(g, 'k', b.cx() + 20, b.cy() - 30, 1.);
    TouchModel m2 = TouchModel.deserialize(m.serialize());
    assertEquals(m.profile("test").dx('k'), m2.profile("test").dx('k'), 1e-9);
    assertEquals(m.profile("test").dy('k'), m2.profile("test").dy('k'), 1e-9);
    assertEquals(m.profile("test").sigma_x(), m2.profile("test").sigma_x(), 1e-9);
    assertEquals(0., TouchModel.deserialize("garbage\n\n").profile("test").count(), 0.);
  }

  /** Typing 'g' at its center and having it corrected to 'h' must not teach
      that 'h' is touched one key to the left. */
  @Test
  public void learner_ignores_distant_taps()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    TouchLearner l = new TouchLearner(m);
    for (int i = 0; i < 20; i++)
    {
      for (char c : "tge".toCharArray())
      {
        KeyGrid.Box b = g.for_letter(c);
        l.typed("" + c, new Tap(g, b.cx(), b.cy(), b), null);
      }
      l.replaced("tge", "the");
      l.typed(" ", null, null);
    }
    assertEquals(0., m.profile("test").dx('h'), 1e-9);
    assertEquals(40., m.profile("test").count(), 1e-9);
  }

  @Test
  public void learner_labels()
  {
    KeyGrid g = qwerty();
    TouchModel m = new TouchModel();
    TouchLearner l = new TouchLearner(m);
    KeyGrid.Box bg = g.for_letter('g'), bh = g.for_letter('h');
    // 'g' typed on the side of 'h', erased, then 'h' typed.
    Tap miss = new Tap(g, bg.right - 0.1f * W, bg.cy(), bg);
    l.typed("g", miss, null);
    l.erased();
    l.typed("h", new Tap(g, bh.cx(), bh.cy(), bh), null);
    l.typed("i", null, null);
    assertEquals(0., m.profile("test").count(), 0.);
    // Nothing is learned from a word that is not in the dictionary.
    TouchLearner.Dictionary none = new TouchLearner.Dictionary()
    {
      public boolean is_known(String w) { return false; }
    };
    l.typed(" ", null, none);
    assertEquals(0., m.profile("test").count(), 0.);
    TouchLearner.Dictionary all = new TouchLearner.Dictionary()
    {
      public boolean is_known(String w) { return true; }
    };
    l.typed("g", miss, all);
    l.erased();
    l.typed("h", new Tap(g, bh.cx(), bh.cy(), bh), all);
    l.typed(" ", null, all);
    // The tap on 'h' and half of the erased tap.
    assertEquals(1.5, m.profile("test").count(), 1e-9);
    assertTrue(m.profile("test").dx('h') < 0.);
    // An undone replacement teaches nothing.
    double before = m.profile("test").count();
    l.typed("g", miss, all);
    l.replaced("g", "h");
    l.undone();
    l.typed("x", null, all);
    assertEquals(before, m.profile("test").count(), 1e-9);
  }
}
