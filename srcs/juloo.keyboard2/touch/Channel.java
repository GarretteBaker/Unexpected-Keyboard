package juloo.keyboard2.touch;

import java.text.Normalizer;

/** Probability of what was typed given the word that the user meant to type.
    The typed word is compared to a candidate word letter by letter, allowing
    for letters that were replaced, added, forgotten or swapped. When the
    position of the touches is known, replacing a letter by one of its
    neighbours on the keyboard is much more likely than replacing it by a
    distant one.

    No dependency on Android. */
public final class Channel
{
  /** Log probability of typing a letter that was not meant. */
  static final double LOG_INSERT = Math.log(0.004);
  /** Log probability of forgetting a letter. */
  static final double LOG_OMIT = Math.log(0.004);
  /** Apostrophes and other characters that are not letter keys are often left
      out on purpose. */
  static final double LOG_OMIT_NON_LETTER = Math.log(0.2);
  /** Log probability of typing two letters in the wrong order. */
  static final double LOG_SWAP = Math.log(0.002);
  /** When the position of the touch is not known. */
  static final double LOG_SAME_BLIND = Math.log(0.97);
  static final double LOG_REPLACE_BLIND = Math.log(0.001);
  /** The candidate continues after what was typed. Cost for the first
      missing letter and for each of the following. */
  static final double LOG_COMPLETE_FIRST = -2.0;
  static final double LOG_COMPLETE_NEXT = -0.25;

  final TouchModel _model;

  public Channel(TouchModel m)
  {
    _model = m;
  }

  public static final class Result
  {
    /** Log probability of the typed characters given the candidate. */
    public double score;
    /** For each typed character, the character of the candidate it stands
        for or [0] if it stands for nothing. */
    public int[] meant;
    /** Number of characters of the candidate that were typed. Smaller than
        the length of the candidate if it is a completion. */
    public int cand_len;
  }

  /** [taps] has the same length as [typed] or is [null]. Entries can be
      [null]. If [allow_completion] is true, the candidate can be longer than
      what was typed. */
  public Result align(String typed, Tap[] taps, String cand,
      boolean allow_completion)
  {
    int n = typed.length(), m = cand.length();
    double[][] d = new double[n + 1][m + 1];
    // 0: start, 1: same position, 2: inserted, 3: omitted, 4: swapped
    byte[][] back = new byte[n + 1][m + 1];
    for (int i = 0; i <= n; i++)
      for (int j = 0; j <= m; j++)
      {
        if (i == 0 && j == 0)
          continue;
        double best = Double.NEGATIVE_INFINITY;
        byte from = 0;
        if (i > 0 && j > 0)
        {
          double v = d[i - 1][j - 1]
            + emit(typed.charAt(i - 1), tap_at(taps, i - 1), cand.charAt(j - 1));
          if (v > best) { best = v; from = 1; }
        }
        if (i > 0)
        {
          double v = d[i - 1][j] + LOG_INSERT
            + ((tap_at(taps, i - 1) != null) ? TouchModel.log_density_random() : 0.);
          if (v > best) { best = v; from = 2; }
        }
        if (j > 0)
        {
          double v = d[i][j - 1]
            + (Character.isLetter(cand.charAt(j - 1)) ? LOG_OMIT : LOG_OMIT_NON_LETTER);
          if (v > best) { best = v; from = 3; }
        }
        if (i > 1 && j > 1
            && same_letter(typed.charAt(i - 2), cand.charAt(j - 1))
            && same_letter(typed.charAt(i - 1), cand.charAt(j - 2))
            && !same_letter(typed.charAt(i - 1), typed.charAt(i - 2)))
        {
          double v = d[i - 2][j - 2] + LOG_SWAP
            + emit(typed.charAt(i - 2), tap_at(taps, i - 2), cand.charAt(j - 1))
            + emit(typed.charAt(i - 1), tap_at(taps, i - 1), cand.charAt(j - 2));
          if (v > best) { best = v; from = 4; }
        }
        d[i][j] = best;
        back[i][j] = from;
      }
    Result r = new Result();
    r.cand_len = m;
    r.score = d[n][m];
    if (allow_completion)
      for (int j = 0; j < m; j++)
      {
        double v = d[n][j] + LOG_COMPLETE_FIRST + LOG_COMPLETE_NEXT * (m - j - 1);
        if (v > r.score) { r.score = v; r.cand_len = j; }
      }
    r.meant = new int[n];
    int i = n, j = r.cand_len;
    while (i > 0 || j > 0)
    {
      switch (back[i][j])
      {
        case 1: r.meant[i - 1] = cand.charAt(j - 1); i--; j--; break;
        case 2: i--; break;
        case 3: j--; break;
        case 4:
          r.meant[i - 1] = cand.charAt(j - 1);
          r.meant[i - 2] = cand.charAt(j - 2);
          i -= 2; j -= 2;
          break;
        default: i = 0; j = 0; break; // Unreachable
      }
    }
    return r;
  }

  /** Log probability of the typed characters if the user meant exactly what
      was typed. */
  public double literal(String typed, Tap[] taps)
  {
    double s = 0.;
    for (int i = 0; i < typed.length(); i++)
      s += emit(typed.charAt(i), tap_at(taps, i), typed.charAt(i));
    return s;
  }

  /** Log probability of the [i]th typed character if the user meant to type
      [c]. */
  double emit(char typed, Tap tap, char c)
  {
    if (tap != null)
    {
      KeyGrid.Box b = tap.grid.for_letter(base_letter(c));
      if (b != null)
        return _model.log_density(tap.grid, b, tap.x, tap.y);
      return TouchModel.log_density_random() + LOG_REPLACE_BLIND;
    }
    return same_letter(typed, c) ? LOG_SAME_BLIND : LOG_REPLACE_BLIND;
  }

  static Tap tap_at(Tap[] taps, int i)
  {
    return (taps == null) ? null : taps[i];
  }

  static boolean same_letter(char a, char b)
  {
    return a == b || base_letter(a) == base_letter(b);
  }

  /** Lower case letter without its diacritics. */
  public static char base_letter(char c)
  {
    c = Character.toLowerCase(c);
    if (c < 0x80)
      return c;
    String d = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
    return d.charAt(0);
  }
}
