package juloo.keyboard2.touch;

import java.util.ArrayList;
import java.util.List;

/** Position of the keys of a layout in pixels, as drawn on screen. Immutable.
    This has no dependency on Android and is used for resolving which key a
    touch was meant for. */
public final class KeyGrid
{
  public static final class Box
  {
    /** Area of the key, in pixels. */
    public final float left, top, right, bottom;
    /** Lower case letter typed by tapping the key or [0] if the key doesn't
        type a letter. Only letter keys take part in the touch model. */
    public final int letter;
    /** Opaque value identifying the key, a [KeyboardData.Key]. */
    public final Object key;

    public Box(float l, float t, float r, float b, int letter_, Object key_)
    {
      left = l; top = t; right = r; bottom = b;
      letter = letter_;
      key = key_;
    }

    public float cx() { return (left + right) / 2f; }
    public float cy() { return (top + bottom) / 2f; }

    public boolean contains(float x, float y)
    {
      return x >= left && x < right && y >= top && y < bottom;
    }

    /** Squared distance from a point to the area of the key, [0] if the point
        is inside. [sx] and [sy] are the size of one unit in each direction. */
    public float dist2(float x, float y, float sx, float sy)
    {
      float dx = Math.max(Math.max(left - x, x - right), 0f) / sx;
      float dy = Math.max(Math.max(top - y, y - bottom), 0f) / sy;
      return dx * dx + dy * dy;
    }
  }

  public final Box[] boxes;
  /** Width in pixels of a key of width [1]. Unit for horizontal distances. */
  public final float unit_w;
  /** Height in pixels of a row of height [1]. Unit for vertical distances. */
  public final float unit_h;
  /** Identify the layout, orientation and size. Touch statistics are kept
      separately for each profile. */
  public final String profile;

  public KeyGrid(List<Box> boxes_, float unit_w_, float unit_h_, String profile_)
  {
    boxes = boxes_.toArray(new Box[0]);
    unit_w = unit_w_;
    unit_h = unit_h_;
    profile = profile_;
  }

  /** The key whose area contains the point or [null]. */
  public Box at(float x, float y)
  {
    for (Box b : boxes)
      if (b.contains(x, y))
        return b;
    return null;
  }

  /** The key closest to the point, for touches that land between keys or on
      the margins. Returns [null] if no key is within [max_dist] units. */
  public Box nearest(float x, float y, float max_dist)
  {
    Box best = null;
    float best_d = max_dist * max_dist;
    for (Box b : boxes)
    {
      float d = b.dist2(x, y, unit_w, unit_h);
      if (d <= best_d)
      {
        best_d = d;
        best = b;
      }
    }
    return best;
  }

  /** The key typing the given letter. Case is ignored. */
  public Box for_letter(int c)
  {
    c = Character.toLowerCase(c);
    for (Box b : boxes)
      if (b.letter == c)
        return b;
    return null;
  }

  /** Letter keys which centers are within [max_dist] units of the point. */
  public List<Box> letters_near(float x, float y, float max_dist)
  {
    ArrayList<Box> out = new ArrayList<Box>();
    for (Box b : boxes)
    {
      if (b.letter == 0)
        continue;
      float dx = (b.cx() - x) / unit_w;
      float dy = (b.cy() - y) / unit_h;
      if (dx * dx + dy * dy <= max_dist * max_dist)
        out.add(b);
    }
    return out;
  }
}
