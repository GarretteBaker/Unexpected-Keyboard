package juloo.keyboard2.suggestions;

import java.io.FileInputStream;
import java.util.ArrayList;
import juloo.keyboard2.touch.KeyGrid;
import juloo.keyboard2.touch.Tap;
import juloo.keyboard2.touch.TouchModel;
import juloo.keyboard2.touch.TouchModelTest;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

public class RankerTest
{
  static NgramModel ngrams;
  static Ranker ranker;
  static KeyGrid grid = TouchModelTest.qwerty();

  /** The most frequent words of the ngram table as a dictionary. */
  static final class TestLexicon implements Ranker.Lexicon
  {
    static final int SIZE = 20000;

    public int find(String word)
    {
      int id = ngrams._ids.containsKey(word) ? ngrams._ids.get(word) : -1;
      return (id >= 1 && id < SIZE) ? id : -1;
    }

    public int[] completions(String prefix, int count)
    {
      ArrayList<Integer> out = new ArrayList<Integer>();
      for (int i = 1; i < SIZE && out.size() < count; i++)
        if (word(i).startsWith(prefix))
          out.add(i);
      return to_array(out);
    }

    /** Like the real dictionary, adding a suffix of any length is one
        edition. */
    public int[] near(String word, int dist, int count)
    {
      ArrayList<Integer> out = new ArrayList<Integer>();
      for (int i = 1; i < SIZE && out.size() < count; i++)
      {
        String w = word(i);
        int best = levenshtein(word, w);
        for (int l = 1; l < w.length(); l++)
          best = Math.min(best, levenshtein(word, w.substring(0, l)) + 1);
        if (best == dist)
          out.add(i);
      }
      return to_array(out);
    }

    public String word(int index) { return ngrams.word(index); }

    public int freq(int index)
    {
      return Math.max(0, 15 - (int)(-ngrams.log_unigram(index) / 1.2));
    }

    static int[] to_array(ArrayList<Integer> l)
    {
      int[] out = new int[l.size()];
      for (int i = 0; i < out.length; i++)
        out[i] = l.get(i);
      return out;
    }

    static int levenshtein(String a, String b)
    {
      int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
      for (int j = 0; j <= b.length(); j++)
        prev[j] = j;
      for (int i = 1; i <= a.length(); i++)
      {
        cur[0] = i;
        for (int j = 1; j <= b.length(); j++)
          cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1,
              prev[j - 1] + ((a.charAt(i - 1) == b.charAt(j - 1)) ? 0 : 1));
        int[] t = prev; prev = cur; cur = t;
      }
      return prev[b.length()];
    }
  }

  @BeforeClass
  public static void load() throws Exception
  {
    FileInputStream inp = new FileInputStream("assets/ngrams/en.bin");
    ngrams = NgramModel.load(inp);
    inp.close();
    ranker = new Ranker(new TestLexicon(), ngrams, new TouchModel());
  }

  /** Taps at the center of the keys typing [word]. */
  static Tap[] taps(String word)
  {
    Tap[] t = new Tap[word.length()];
    for (int i = 0; i < t.length; i++)
    {
      KeyGrid.Box b = grid.for_letter(word.charAt(i));
      t[i] = new Tap(grid, b.cx(), b.cy(), b);
    }
    return t;
  }

  /** Move the tap [i] by [dx, dy] key units. */
  static Tap[] moved(Tap[] t, int i, float dx, float dy)
  {
    t[i] = new Tap(grid, t[i].x + dx * grid.unit_w, t[i].y + dy * grid.unit_h,
        t[i].box);
    return t;
  }

  static Ranker.Result suggest(String typed, Tap[] taps, String prev)
  {
    return ranker.suggest(typed, typed, taps, prev, 3);
  }

  @Test
  public void ngram_table()
  {
    int i = ngrams.id("i"), am = ngrams.id("am"), the = ngrams.id("the");
    assertTrue(i > 0 && am > 0 && the > 0);
    double uni_am = ngrams.log_unigram(am);
    assertTrue(ngrams.logp(i, am, uni_am) > uni_am + 1.);
    assertTrue(ngrams.logp(the, am, uni_am) < uni_am);
    assertEquals(uni_am, ngrams.logp(-1, am, uni_am), 1e-9);
  }

  @Test
  public void neighbour_letters()
  {
    Ranker.Result r = suggest("hwllo", moved(taps("hwllo"), 1, 0.35f, 0f), null);
    assertEquals("hello", r.words.get(0));
    assertTrue(r.autocorrect);
    r = suggest("tge", taps("tge"), null);
    assertEquals("the", r.words.get(0));
    assertTrue(r.autocorrect);
  }

  @Test
  public void known_word_stays_first()
  {
    assertEquals("cat", suggest("cat", taps("cat"), null).words.get(0));
    assertEquals("form", suggest("form", taps("form"), null).words.get(0));
    assertEquals("cat", suggest("cat", null, null).words.get(0));
  }

  @Test
  public void swapped_and_missing_letters()
  {
    assertEquals("the", suggest("teh", taps("teh"), null).words.get(0));
    assertEquals("because", suggest("becuase", taps("becuase"), null).words.get(0));
    assertEquals("tomorrow", suggest("tomorow", taps("tomorow"), null).words.get(0));
    assertEquals("don't", suggest("dont", taps("dont"), null).words.get(0));
  }

  @Test
  public void touch_position_decides()
  {
    // 'k' is next to 'l' and under 'o'. "good" is more frequent than "gold".
    Ranker.Result r = suggest("gokd", moved(taps("gokd"), 2, 0.45f, 0f), null);
    assertEquals("gold", r.words.get(0));
    r = suggest("gokd", moved(taps("gokd"), 2, 0.25f, -0.45f), null);
    assertEquals("good", r.words.get(0));
  }

  @Test
  public void previous_word()
  {
    // "yoi" is one letter from "you" and from "yo".
    assertEquals("you", suggest("yoi", taps("yoi"), "thank").words.get(0));
    // Completion depends on the previous word.
    assertEquals("morning", suggest("mo", taps("mo"), "good").words.get(0));
  }

  @Test
  public void unknown_words_are_left_alone()
  {
    assertFalse(suggest("xqzvkw", taps("xqzvkw"), null).autocorrect);
    assertFalse(suggest("kubernetes", taps("kubernetes"), null).autocorrect);
  }

  @Test
  public void next_words()
  {
    ArrayList<String> w = ranker.next_words("thank", 3);
    assertEquals("you", w.get(0));
    w = ranker.next_words(Ranker.SENTENCE_START, 3);
    assertEquals(3, w.size());
    for (String s : w)
      assertTrue(s, Character.isUpperCase(s.charAt(0)));
    assertEquals(0, ranker.next_words(null, 3).size());
  }

  @Test
  public void letter_prior()
  {
    TouchModel.LetterPrior p = ranker.letter_prior("th", null);
    assertTrue(p.logp('e') > p.logp('r'));
    assertTrue(p.logp('e') > p.logp('z') + 2.);
    p = ranker.letter_prior("q", null);
    assertTrue(p.logp('u') > p.logp('w') + 2.);
    p = ranker.letter_prior("", "thank");
    assertTrue(p.logp('y') > p.logp('t'));
    assertNull(ranker.letter_prior("", null));
    assertNull(ranker.letter_prior("zzzq", null));
  }

  @Test
  public void previous_word_of_text()
  {
    assertEquals("hello", Ranker.previous_word("hello wor", true));
    assertEquals("hello", Ranker.previous_word("hello ", true));
    assertEquals("hello", Ranker.previous_word("oh, hello, wor", true));
    assertEquals("don't", Ranker.previous_word("I don't kn", true));
    assertSame(Ranker.SENTENCE_START, Ranker.previous_word("", true));
    assertSame(Ranker.SENTENCE_START, Ranker.previous_word("Hel", true));
    assertSame(Ranker.SENTENCE_START, Ranker.previous_word("Done. Th", true));
    assertSame(Ranker.SENTENCE_START, Ranker.previous_word("Why?\n", true));
    assertNull(Ranker.previous_word("Hel", false));
    assertNull(Ranker.previous_word("llo wor", false));
    assertNull(Ranker.previous_word("(hello) wor", true));
    assertEquals("is", Ranker.previous_word("llo is wor", false));
  }
}
