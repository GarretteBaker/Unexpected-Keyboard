package juloo.keyboard2.touch;

import java.util.ArrayList;

/** Remember the taps that typed the current word and teach the [TouchModel]
    which key each tap was meant for.

    A tap is learned from when there is evidence of the key that was meant:
    - The word is finished and is in the dictionary: each tap was meant for
      the letter it typed.
    - A suggestion replaced the word: each tap was meant for the corresponding
      letter of the suggestion. This is not learned if the replacement is
      undone right after.
    - A letter was erased and an other letter typed in its place: the erased
      tap was probably meant for the new letter, if the keys are close.

    No dependency on Android. */
public final class TouchLearner
{
  /** Weight for taps of words when there is no dictionary to check them. */
  static final double WEIGHT_UNCHECKED = 0.5;
  /** Weight for an erased tap, labelled with the letter that replaced it. */
  static final double WEIGHT_ERASED = 0.5;
  /** An erased tap is ignored if further than that from the new key. */
  static final double ERASED_MAX_DIST = 1.5;

  public static interface Dictionary
  {
    public boolean is_known(String word);
  }

  static final class Labelled
  {
    final Tap tap; final int letter; final double weight;
    Labelled(Tap t, int l, double w) { tap = t; letter = l; weight = w; }
  }

  final TouchModel _model;
  final Channel _channel;
  boolean _enabled = true;

  /** Characters of the current word and the taps that typed them. Entries of
      [_taps] can be [null]. */
  final StringBuilder _chars = new StringBuilder();
  final ArrayList<Tap> _taps = new ArrayList<Tap>();
  /** Erased taps that were given a label. Learned when the word ends. */
  final ArrayList<Labelled> _erased = new ArrayList<Labelled>();
  /** The last erased tap, if nothing happened since. */
  Tap _last_erased = null;
  /** Learned at the next action, unless that action is an undo. */
  ArrayList<Labelled> _pending = null;

  public TouchLearner(TouchModel m)
  {
    _model = m;
    _channel = new Channel(m);
  }

  /** When disabled, taps are still remembered for the suggestions but nothing
      is learned. */
  public void set_enabled(boolean e)
  {
    _enabled = e;
  }

  /** Text was typed. [tap] is the tap that typed it or [null]. [dict] might
      be [null]. */
  public void typed(String text, Tap tap, Dictionary dict)
  {
    commit_pending();
    boolean single = text.codePointCount(0, text.length()) == 1;
    for (int i = 0; i < text.length(); i++)
    {
      char c = text.charAt(i);
      if (is_word_char(c))
      {
        Tap t = (single && tap != null && tap.box.letter != 0) ? tap : null;
        if (t != null && _last_erased != null
            && _last_erased.box.letter != t.box.letter
            && dist(_last_erased, t.box) <= ERASED_MAX_DIST)
          _erased.add(new Labelled(_last_erased, t.box.letter, WEIGHT_ERASED));
        _chars.append(c);
        _taps.add(t);
      }
      else
        end_word(dict);
      _last_erased = null;
    }
  }

  /** The character before the cursor was erased. */
  public void erased()
  {
    commit_pending();
    int len = _chars.length();
    if (len == 0)
    {
      clear();
      return;
    }
    _last_erased = _taps.remove(len - 1);
    _chars.setLength(len - 1);
  }

  /** The word [old_word] was replaced by [new_word]. */
  public void replaced(String old_word, String new_word)
  {
    commit_pending();
    Tap[] taps = taps_for(old_word);
    if (taps != null)
    {
      Channel.Result r = _channel.align(old_word, taps, new_word, true);
      ArrayList<Labelled> batch = new ArrayList<Labelled>(_erased);
      for (int i = 0; i < taps.length; i++)
        if (taps[i] != null && r.meant[i] != 0)
          batch.add(new Labelled(taps[i], Channel.base_letter((char)r.meant[i]), 1.));
      _pending = batch;
    }
    clear();
  }

  /** The last replacement was undone. */
  public void undone()
  {
    _pending = null;
    clear();
  }

  /** The cursor moved or something else happened to the text. */
  public void reset()
  {
    commit_pending();
    clear();
  }

  /** The taps that typed [word] or [null] if they are not known. Entries can
      be [null]. */
  public Tap[] taps_for(String word)
  {
    if (word.length() == 0 || !word.contentEquals(_chars))
      return null;
    return _taps.toArray(new Tap[0]);
  }

  void end_word(Dictionary dict)
  {
    if (_chars.length() > 0 && _enabled)
    {
      double w = 1.;
      boolean known = true;
      if (dict == null)
        w = WEIGHT_UNCHECKED;
      else
        known = dict.is_known(_chars.toString());
      if (known)
      {
        for (int i = 0; i < _taps.size(); i++)
        {
          Tap t = _taps.get(i);
          if (t != null)
            _model.observe(t.grid, t.box.letter, t.x, t.y, w);
        }
        learn(_erased);
      }
    }
    clear();
  }

  void commit_pending()
  {
    if (_pending != null)
      learn(_pending);
    _pending = null;
  }

  void learn(ArrayList<Labelled> batch)
  {
    if (!_enabled)
      return;
    for (Labelled l : batch)
      _model.observe(l.tap.grid, l.letter, l.tap.x, l.tap.y, l.weight);
  }

  void clear()
  {
    _chars.setLength(0);
    _taps.clear();
    _erased.clear();
    _last_erased = null;
  }

  static double dist(Tap t, KeyGrid.Box b)
  {
    double dx = (t.x - b.cx()) / t.grid.unit_w;
    double dy = (t.y - b.cy()) / t.grid.unit_h;
    return Math.sqrt(dx * dx + dy * dy);
  }

  /** Same definition as [CurrentlyTypedWord.is_word_char]. */
  static boolean is_word_char(char c)
  {
    return Character.isLetterOrDigit(c) || c == '\'';
  }
}
