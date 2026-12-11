package juloo.keyboard2.touch;

/** A key pressed without swiping. */
public final class Tap
{
  /** Layout at the time of the tap. */
  public final KeyGrid grid;
  /** Position where the finger first touched the screen, in pixels. */
  public final float x, y;
  /** The key that was pressed. */
  public final KeyGrid.Box box;

  public Tap(KeyGrid grid_, float x_, float y_, KeyGrid.Box box_)
  {
    grid = grid_;
    x = x_;
    y = y_;
    box = box_;
  }
}
