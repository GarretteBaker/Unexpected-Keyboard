package juloo.keyboard2.suggestions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import juloo.keyboard2.touch.Channel;
import juloo.keyboard2.touch.Tap;
import juloo.keyboard2.touch.TouchModel;

/** Choose the words to suggest. Each candidate word is given the score
    [log P(word | previous word) + log P(what was typed | word)], see
    [NgramModel] and [Channel].

    No dependency on Android. */
public final class Ranker
{
  /** Access to the dictionary. */
  public static interface Lexicon
  {
    /** Index of a word or [-1]. */
    public int find(String word);
    /** Most frequent words starting with [prefix]. */
    public int[] completions(String prefix, int count);
    /** Most frequent words at [dist] editions from [word]. */
    public int[] near(String word, int dist, int count);
    public String word(int index);
    /** From 0 to 15, higher is more frequent. */
    public int freq(int index);
  }

  /** Previous word standing for the start of a sentence. */
  public static final String SENTENCE_START = "<s>";

  /** Log probability given to a word that is not in the dictionary. */
  static final double LOG_UNKNOWN_WORD = -17.;
  /** A typed word that is in the dictionary is only replaced as the first
      suggestion by a word that scores higher by this margin. */
  static final double KNOWN_WORD_MARGIN = 2.5;
  /** Weight of the uniform distribution in the letter probabilities. */
  static final double LETTER_UNIFORM = 0.2;

  public static final class Result
  {
    /** Best suggestion first. */
    public final ArrayList<String> words = new ArrayList<String>();
    /** Whether the first suggestion is more likely than what was typed. */
    public boolean autocorrect = false;
  }

  final Lexicon _lex;
  /** Might be [null]. */
  final NgramModel _ngrams;
  final Channel _channel;

  public Ranker(Lexicon lex, NgramModel ngrams, TouchModel touch)
  {
    _lex = lex;
    _ngrams = ngrams;
    _channel = new Channel(touch);
  }

  static final class Scored
  {
    final int index; final String word; final double score;
    Scored(int i, String w, double s) { index = i; word = w; score = s; }
  }

  /** [typed] is the word being typed, not empty. [query] is [typed] in the
      form expected by the dictionary. [taps] are the taps that typed it or
      [null]. [prev] is the previous word, [SENTENCE_START] or [null] if
      unknown. */
  public Result suggest(String typed, String query, Tap[] taps, String prev,
      int count)
  {
    Result res = new Result();
    int len = typed.length();
    int exact = _lex.find(query);
    LinkedHashSet<Integer> cands = new LinkedHashSet<Integer>();
    if (exact >= 0)
      cands.add(exact);
    add_all(cands, _lex.completions(query, 8));
    if (len >= 3)
      add_all(cands, _lex.near(query, 1, 16));
    if (len >= 5)
      add_all(cands, _lex.near(query, 2, 12));
    // Two letters in the wrong order is 2 editions for the dictionary.
    for (int i = 0; i + 1 < len; i++)
    {
      int idx = _lex.find(query.substring(0, i) + query.charAt(i + 1)
          + query.charAt(i) + query.substring(i + 2));
      if (idx >= 0)
        cands.add(idx);
    }
    String typed_lower = typed.toLowerCase();
    int prev_id = prev_id(prev);
    ArrayList<Scored> scored = new ArrayList<Scored>();
    for (int idx : cands)
    {
      String w = _lex.word(idx);
      double s = log_word(w, idx, prev_id)
        + _channel.align(typed_lower, taps, w.toLowerCase(), true).score;
      scored.add(new Scored(idx, w, s));
    }
    Collections.sort(scored, new Comparator<Scored>()
    {
      public int compare(Scored a, Scored b)
      {
        return Double.compare(b.score, a.score);
      }
    });
    // Keep a known word first unless an other word is much more likely.
    if (exact >= 0 && scored.get(0).index != exact)
      for (int i = 1; i < scored.size(); i++)
        if (scored.get(i).index == exact)
        {
          if (scored.get(0).score < scored.get(i).score + KNOWN_WORD_MARGIN)
            scored.add(0, scored.remove(i));
          break;
        }
    for (int i = 0; i < scored.size() && res.words.size() < count; i++)
      if (!res.words.contains(scored.get(i).word))
        res.words.add(scored.get(i).word);
    if (scored.size() > 0)
    {
      double literal = _channel.literal(typed_lower, taps) + LOG_UNKNOWN_WORD;
      res.autocorrect = scored.get(0).score > literal;
    }
    return res;
  }

  /** Words that are likely to follow [prev]. */
  public ArrayList<String> next_words(String prev, int count)
  {
    ArrayList<String> out = new ArrayList<String>();
    int prev_id = prev_id(prev);
    if (_ngrams == null || prev_id < 0)
      return out;
    for (int id : _ngrams.following(prev_id, count * 3))
    {
      String w = in_lexicon(_ngrams.word(id));
      if (w == null)
        continue;
      if (prev_id == NgramModel.START)
        w = capitalize(w);
      if (!out.contains(w))
        out.add(w);
      if (out.size() >= count)
        break;
    }
    return out;
  }

  /** Probability of the letters that might come after [query], the start of
      a word in the form expected by the dictionary. Might be empty. Returns
      [null] if nothing is known. */
  public TouchModel.LetterPrior letter_prior(String query, String prev)
  {
    final double[] p = new double[26];
    double total = 0.;
    int prev_id = prev_id(prev);
    int len = query.length();
    if (len == 0)
    {
      if (_ngrams == null || prev_id < 0)
        return null;
      // Words following [prev] and the remaining weight spread like the
      // first letters of frequent words.
      double backoff = 1.;
      for (int id : _ngrams.following(prev_id, 400))
      {
        double pw = Math.exp(_ngrams.logp(prev_id, id, -99.));
        backoff -= pw;
        total += add_letter(p, _ngrams.word(id).charAt(0), pw);
      }
      double[] first = first_letters();
      for (int i = 0; i < 26; i++)
      {
        p[i] += Math.max(backoff, 0.) * first[i];
        total += Math.max(backoff, 0.) * first[i];
      }
    }
    else
    {
      for (int idx : _lex.completions(query, 30))
      {
        String w = _lex.word(idx);
        if (w.length() <= len)
          continue;
        total += add_letter(p, Channel.base_letter(w.charAt(len)),
            Math.exp(log_word(w, idx, prev_id)));
      }
    }
    if (total <= 0.)
      return null;
    final double total_ = total;
    return new TouchModel.LetterPrior()
    {
      public double logp(int letter)
      {
        double pl = (letter >= 'a' && letter <= 'z') ? p[letter - 'a'] / total_ : 0.;
        return Math.log((1. - LETTER_UNIFORM) * pl + LETTER_UNIFORM / 26.);
      }
    };
  }

  static double add_letter(double[] p, char c, double w)
  {
    if (c < 'a' || c > 'z')
      return 0.;
    p[c - 'a'] += w;
    return w;
  }

  double[] _first_letters = null;

  /** Distribution of the first letter of words, without context. */
  double[] first_letters()
  {
    if (_first_letters != null)
      return _first_letters;
    double[] p = new double[26];
    double total = 0.;
    for (int id = 1; id < _ngrams._words.length; id++)
      total += add_letter(p, _ngrams.word(id).charAt(0),
          Math.exp(_ngrams.log_unigram(id)));
    for (int i = 0; i < 26; i++)
      p[i] /= total;
    _first_letters = p;
    return p;
  }

  /** Log probability of a word of the dictionary after the word [prev_id]. */
  double log_word(String word, int index, int prev_id)
  {
    if (_ngrams == null)
      // Frequencies in the dictionary are ranks from 0 to 15. This is an
      // arbitrary mapping to probabilities.
      return -6. - 0.75 * (15 - _lex.freq(index));
    int id = _ngrams.id(word);
    // Words that are not in the table appeared less than 3 times in the
    // corpus.
    double unigram = (id >= 0) ? _ngrams.log_unigram(id) :
      Math.log(1. / _ngrams.total_tokens) + 0.3 * (_lex.freq(index) - 8);
    return _ngrams.logp(prev_id, id, unigram);
  }

  int prev_id(String prev)
  {
    if (prev == null || _ngrams == null)
      return -1;
    if (prev == SENTENCE_START)
      return NgramModel.START;
    return _ngrams.id(prev);
  }

  /** The word as written in the dictionary or [null]. Words of the ngram
      table are lower case. */
  String in_lexicon(String w)
  {
    int idx = _lex.find(w);
    if (idx < 0)
      idx = _lex.find(capitalize(w));
    return (idx < 0) ? null : _lex.word(idx);
  }

  /** The word before the word being typed. [before] is the text before the
      cursor, [complete] is whether it starts at the beginning of the editor.
      Returns [SENTENCE_START] if the word being typed starts a sentence and
      [null] if the previous word is not known. */
  public static String previous_word(CharSequence before, boolean complete)
  {
    int i = before.length();
    while (i > 0 && is_word_char(before.charAt(i - 1)))
      i--;
    while (i > 0 && before.charAt(i - 1) == ' ')
      i--;
    if (i == 0)
      return complete ? SENTENCE_START : null;
    char c = before.charAt(i - 1);
    if (c == '.' || c == '!' || c == '?' || c == '\n')
      return SENTENCE_START;
    if (c == ',' || c == ';' || c == ':')
    {
      i--;
      while (i > 0 && before.charAt(i - 1) == ' ')
        i--;
    }
    int end = i;
    while (i > 0 && is_word_char(before.charAt(i - 1)))
      i--;
    // The word might be cut if it is at the start of [before].
    if (i == end || (i == 0 && !complete))
      return null;
    return before.subSequence(i, end).toString();
  }

  static boolean is_word_char(char c)
  {
    return Character.isLetterOrDigit(c) || c == '\'';
  }

  public static String capitalize(String w)
  {
    return w.substring(0, 1).toUpperCase() + w.substring(1);
  }

  static void add_all(LinkedHashSet<Integer> dst, int[] src)
  {
    for (int i : src)
      dst.add(i);
  }
}
