package juloo.keyboard2.touch;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Statistics about where the user touches the screen relative to the center
    of the key they meant to press. For each letter key, the mean offset is
    learned. The spread is learned for the whole keyboard.

    Distances are in key units: [1] is the width of a key horizontally and the
    height of a row vertically.

    No dependency on Android. Not thread safe. */
public final class TouchModel
{
  /** Spread assumed before anything is learned, in key units. */
  static final double PRIOR_SIGMA_X = 0.32;
  static final double PRIOR_SIGMA_Y = 0.30;
  /** Weight of the assumed spread, in number of touches. */
  static final double PRIOR_SIGMA_N = 40.;
  static final double MIN_SIGMA = 0.18;
  static final double MAX_SIGMA = 0.50;
  /** The offset of a key is pulled toward the offset of the whole keyboard
      with the weight of that many touches. */
  static final double KEY_PRIOR_N = 8.;
  /** The offset of the whole keyboard is pulled toward [0]. */
  static final double GLOBAL_PRIOR_N = 20.;
  /** Offsets can't grow larger than this. */
  static final double MAX_OFFSET = 0.35;
  /** Statistics are scaled down when the count goes over this value, this
      makes old touches count less than recent ones. */
  static final double MAX_N = 300.;
  /** Touches further than this from where the key is expected to be touched
      are ignored when learning. A touch at the center of a neighbour key is at
      distance [1], it says nothing about where the meant key is usually
      touched. */
  static final double OUTLIER_DIST = 0.85;
  /** Spread used for choosing the key under a touch. It is fixed to bound how
      far the limit between two keys can move. */
  static final double HIT_SIGMA = 0.30;
  /** Bound on the effect of the letter probabilities when choosing the key
      under a touch, in nats. The limit between two keys can't move by more than
      [HIT_SIGMA^2 * PRIOR_MAX_NATS] key units, which is [0.18]. */
  static final double PRIOR_MAX_NATS = 2.0;
  /** Probability that a touch has nothing to do with the intended key. */
  static final double EPS_RANDOM = 0.01;
  /** Area of the keyboard on which a random touch can land, in key units. */
  static final double RANDOM_AREA = 30.;
  /** A touch outside of every key is given to the nearest key if within this
      distance. */
  public static final float SNAP_DIST = 1.0f;

  static final class Stat
  {
    double n = 0., sx = 0., sy = 0.;
  }

  public static final class Profile
  {
    final HashMap<Integer, Stat> _keys = new HashMap<Integer, Stat>();
    final Stat _global = new Stat();
    /** Sum of the squared distances to the expected position. */
    double _vn = 0., _vxx = 0., _vyy = 0.;

    double global_dx() { return _global.sx / (_global.n + GLOBAL_PRIOR_N); }
    double global_dy() { return _global.sy / (_global.n + GLOBAL_PRIOR_N); }

    /** Learned horizontal offset for a letter key, in key units. */
    public double dx(int letter)
    {
      Stat s = _keys.get(letter);
      double g = global_dx();
      if (s == null)
        return clamp(g);
      return clamp((s.sx + KEY_PRIOR_N * g) / (s.n + KEY_PRIOR_N));
    }

    public double dy(int letter)
    {
      Stat s = _keys.get(letter);
      double g = global_dy();
      if (s == null)
        return clamp(g);
      return clamp((s.sy + KEY_PRIOR_N * g) / (s.n + KEY_PRIOR_N));
    }

    public double sigma_x()
    {
      double v = (_vxx + PRIOR_SIGMA_N * PRIOR_SIGMA_X * PRIOR_SIGMA_X)
        / (_vn + PRIOR_SIGMA_N);
      return Math.min(MAX_SIGMA, Math.max(MIN_SIGMA, Math.sqrt(v)));
    }

    public double sigma_y()
    {
      double v = (_vyy + PRIOR_SIGMA_N * PRIOR_SIGMA_Y * PRIOR_SIGMA_Y)
        / (_vn + PRIOR_SIGMA_N);
      return Math.min(MAX_SIGMA, Math.max(MIN_SIGMA, Math.sqrt(v)));
    }

    /** Number of touches learned from. */
    public double count() { return _global.n; }

    void observe(int letter, double dx, double dy, double weight)
    {
      double ex = dx - dx(letter), ey = dy - dy(letter);
      _vn += weight; _vxx += weight * ex * ex; _vyy += weight * ey * ey;
      if (_vn > MAX_N * 4)
      {
        double f = MAX_N * 4 / _vn;
        _vn *= f; _vxx *= f; _vyy *= f;
      }
      Stat s = _keys.get(letter);
      if (s == null)
      {
        s = new Stat();
        _keys.put(letter, s);
      }
      add(s, dx, dy, weight, MAX_N);
      add(_global, dx, dy, weight, MAX_N * 10);
    }

    static void add(Stat s, double dx, double dy, double w, double max_n)
    {
      s.n += w; s.sx += w * dx; s.sy += w * dy;
      if (s.n > max_n)
      {
        double f = max_n / s.n;
        s.n *= f; s.sx *= f; s.sy *= f;
      }
    }

    static double clamp(double v)
    {
      return Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v));
    }
  }

  final HashMap<String, Profile> _profiles = new HashMap<String, Profile>();
  /** Whether there are changes that were not saved. */
  public boolean dirty = false;

  public Profile profile(String name)
  {
    Profile p = _profiles.get(name);
    if (p == null)
    {
      p = new Profile();
      _profiles.put(name, p);
    }
    return p;
  }

  public java.util.Set<String> profile_names()
  {
    return new java.util.HashSet<String>(_profiles.keySet());
  }

  public void clear()
  {
    _profiles.clear();
    dirty = true;
  }

  /** Learn that the touch at [x, y] was meant for the key typing [letter].
      [weight] is [1] for a touch which label is trusted. */
  public void observe(KeyGrid grid, int letter, float x, float y, double weight)
  {
    KeyGrid.Box b = grid.for_letter(letter);
    if (b == null)
      return;
    Profile p = profile(grid.profile);
    double dx = (x - b.cx()) / grid.unit_w;
    double dy = (y - b.cy()) / grid.unit_h;
    double ex = dx - p.dx(b.letter), ey = dy - p.dy(b.letter);
    if (ex * ex + ey * ey > OUTLIER_DIST * OUTLIER_DIST)
      return;
    p.observe(b.letter, dx, dy, weight);
    dirty = true;
  }

  /** Log of the probability density of a touch at [x, y] when the user means
      to press the key [b]. The density is over key units. */
  public double log_density(KeyGrid grid, KeyGrid.Box b, float x, float y)
  {
    Profile p = profile(grid.profile);
    double sx = p.sigma_x(), sy = p.sigma_y();
    double dx = (x - b.cx()) / grid.unit_w - p.dx(b.letter);
    double dy = (y - b.cy()) / grid.unit_h - p.dy(b.letter);
    double gauss = Math.exp(-0.5 * (dx * dx / (sx * sx) + dy * dy / (sy * sy)))
      / (2. * Math.PI * sx * sy);
    return Math.log((1. - EPS_RANDOM) * gauss + EPS_RANDOM / RANDOM_AREA);
  }

  /** Log density of a touch that was not meant for any particular key. */
  public static double log_density_random()
  {
    return Math.log(1. / RANDOM_AREA);
  }

  /** Probability of each letter being typed next. */
  public static interface LetterPrior
  {
    /** Log probability of [letter], lower case. */
    public double logp(int letter);
  }

  /** Choose the key that a touch at [x, y] was meant for.
      - A touch that is on no key is given to the nearest key.
      - If [use_offsets] is true, letter keys are moved by their learned
        offsets.
      - If [prior] is not null, likely letters are favored, within bounds.
      Returns [null] if the touch is too far from every key. */
  public KeyGrid.Box resolve(KeyGrid grid, float x, float y,
      boolean use_offsets, LetterPrior prior)
  {
    KeyGrid.Box base = grid.at(x, y);
    if (base == null)
      base = grid.nearest(x, y, SNAP_DIST);
    if (!use_offsets && prior == null)
      return base;
    Profile p = profile(grid.profile);
    List<KeyGrid.Box> near = grid.letters_near(x, y, 1.8f);
    // Whether the touch is on a letter key, after moving keys by their offsets.
    boolean on_letter = false;
    for (KeyGrid.Box b : near)
    {
      float ox = use_offsets ? (float)p.dx(b.letter) * grid.unit_w : 0f;
      float oy = use_offsets ? (float)p.dy(b.letter) * grid.unit_h : 0f;
      if (b.contains(x - ox, y - oy))
      {
        on_letter = true;
        break;
      }
    }
    if (!on_letter)
      return base;
    double max_lp = Double.NEGATIVE_INFINITY;
    if (prior != null)
      for (KeyGrid.Box b : near)
        max_lp = Math.max(max_lp, prior.logp(b.letter));
    KeyGrid.Box best = base;
    double best_score = Double.NEGATIVE_INFINITY;
    for (KeyGrid.Box b : near)
    {
      double dx = (x - b.cx()) / grid.unit_w;
      double dy = (y - b.cy()) / grid.unit_h;
      if (use_offsets)
      {
        dx -= p.dx(b.letter);
        dy -= p.dy(b.letter);
      }
      double score = -0.5 * (dx * dx + dy * dy) / (HIT_SIGMA * HIT_SIGMA);
      if (prior != null)
        score += Math.max(prior.logp(b.letter) - max_lp, -PRIOR_MAX_NATS);
      if (score > best_score)
      {
        best_score = score;
        best = b;
      }
    }
    return best;
  }

  /** Text format, one line per key and one line per profile:
      [profile \t letter \t n \t sx \t sy] and
      [profile \t * \t n \t sx \t sy \t vn \t vxx \t vyy]. */
  public String serialize()
  {
    StringBuilder out = new StringBuilder();
    for (Map.Entry<String, Profile> e : _profiles.entrySet())
    {
      Profile p = e.getValue();
      out.append(e.getKey()).append("\t*\t").append(p._global.n).append('\t')
        .append(p._global.sx).append('\t').append(p._global.sy).append('\t')
        .append(p._vn).append('\t').append(p._vxx).append('\t').append(p._vyy)
        .append('\n');
      for (Map.Entry<Integer, Stat> k : p._keys.entrySet())
      {
        Stat s = k.getValue();
        out.append(e.getKey()).append('\t')
          .appendCodePoint(k.getKey()).append('\t').append(s.n).append('\t')
          .append(s.sx).append('\t').append(s.sy).append('\n');
      }
    }
    return out.toString();
  }

  /** Malformed lines are ignored. */
  public static TouchModel deserialize(String data)
  {
    TouchModel m = new TouchModel();
    for (String line : data.split("\n"))
    {
      String[] f = line.split("\t");
      if (f.length < 5 || f[1].length() == 0)
        continue;
      Profile p = m.profile(f[0]);
      if (f[1].equals("*") && f.length >= 8)
      {
        p._global.n = Double.parseDouble(f[2]);
        p._global.sx = Double.parseDouble(f[3]);
        p._global.sy = Double.parseDouble(f[4]);
        p._vn = Double.parseDouble(f[5]);
        p._vxx = Double.parseDouble(f[6]);
        p._vyy = Double.parseDouble(f[7]);
      }
      else
      {
        Stat s = new Stat();
        s.n = Double.parseDouble(f[2]);
        s.sx = Double.parseDouble(f[3]);
        s.sy = Double.parseDouble(f[4]);
        p._keys.put(f[1].codePointAt(0), s);
      }
    }
    return m;
  }
}
