package juloo.keyboard2.suggestions;

import android.content.res.AssetManager;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import juloo.cdict.Cdict;
import juloo.keyboard2.dict.Dictionaries;
import juloo.keyboard2.Config;
import juloo.keyboard2.ComposeKey;
import juloo.keyboard2.ComposeKeyData;
import juloo.keyboard2.Logs;
import juloo.keyboard2.touch.TouchModel;
import juloo.keyboard2.touch.Tap;
import juloo.keyboard2.touch.TouchLearner;

/** Keep track of the word being typed and provide suggestions for
    [CandidatesView]. */
public final class Suggestions implements TouchLearner.Dictionary
{
  Callback _callback;
  Config _config;
  boolean _enabled;

  /** Current suggestions. The best suggestion is at index [0]. */
  public String[] suggestions = new String[MAX_COUNT];
  /** Number of suggestions at the beginning of the [suggestions] array that
      are not [null]. */
  public int count = 0;
  public String emoji_suggestion = null;
  /** Number of suggestions in [suggestions]. */
  public static final int MAX_COUNT = 3;

  /** Whether the first suggestion is good enough to replace the typed word
      when the space bar is pressed. */
  public boolean autocorrect_ok = false;

  /** Used to load the ngram tables. Might be [null]. */
  AssetManager _assets;
  /** Ranker for the dictionary [_ranker_dict]. */
  Ranker _ranker = null;
  Cdict _ranker_dict = null;
  /** Result of [letter_prior()] for [_prior_key]. */
  TouchModel.LetterPrior _prior = null;
  String _prior_key = null;

  public Suggestions(Callback c, Config conf, AssetManager assets)
  {
    _callback = c;
    _config = conf;
    _assets = assets;
  }

  public void started()
  {
    _enabled = _config.editor_config.should_show_candidates_view;
    clear();
  }

  /** Whether suggestions are shown for the current editor. */
  public boolean is_enabled()
  {
    return _enabled && _config.suggestions_enabled
      && _config.current_dictionary != null;
  }

  /** Whether [word] is in the current dictionary. */
  @Override
  public boolean is_known(String word)
  {
    Cdict dict = _config.current_dictionary;
    if (dict == null)
      return false;
    word = apply_substitutions(word);
    return dict.find(word).found || dict.find(word.toLowerCase()).found;
  }

  /** [taps] are the taps that typed [word] or [null]. */
  /** [taps] are the taps that typed [word] or [null]. [prev] is the word
      before [word], see [CurrentlyTypedWord.prev_word()]. */
  public void currently_typed_word(String word, Tap[] taps, String prev)
  {
    if (!_enabled)
      return;
    if (_config.current_dictionary == null)
      clear();
    else if (word.length() == 0 && _config.next_word_suggestions)
      query_next_words(prev);
    else if (word.length() < 2)
      clear();
    else if (_config.touch_suggestions)
      query_ranked(word, taps, prev);
    else
    {
      query_suggestions(word);
      autocorrect_ok = true;
    }
    _callback.set_suggestions(this);
  }

  /** Probability of the letters that might be typed next or [null]. */
  public TouchModel.LetterPrior letter_prior(String word, String prev)
  {
    if (!is_enabled())
      return null;
    String key = word + "\n" + prev + "\n" + _config.current_dictionary_name;
    if (!key.equals(_prior_key))
    {
      _prior = ranker().letter_prior(apply_substitutions(word).toLowerCase(), prev);
      _prior_key = key;
    }
    return _prior;
  }

  /** The ranker for the current dictionary, which must not be [null]. */
  Ranker ranker()
  {
    Cdict dict = _config.current_dictionary;
    if (_ranker == null || _ranker_dict != dict)
    {
      _ranker = new Ranker(new CdictLexicon(dict),
          load_ngrams(_config.current_dictionary_name), _config.touch_model);
      _ranker_dict = dict;
      _prior_key = null;
    }
    return _ranker;
  }

  /** Load the ngram table for the language of a dictionary. Returns [null]
      if there is none. Tables are named after the language, for example
      [en] for the dictionary [en_US]. */
  NgramModel load_ngrams(String dict_name)
  {
    if (_assets == null || dict_name == null)
      return null;
    String lang = dict_name.split("_")[0];
    try
    {
      if (!Arrays.asList(_assets.list("ngrams")).contains(lang + ".bin"))
        return null;
      InputStream inp = new BufferedInputStream(_assets.open("ngrams/" + lang + ".bin"));
      NgramModel m = NgramModel.load(inp);
      inp.close();
      return m;
    }
    catch (IOException e)
    {
      Logs.exn("Failed to load ngrams for " + dict_name, e);
      return null;
    }
  }

  void query_ranked(String word, Tap[] taps, String prev)
  {
    Ranker.Result r = ranker().suggest(word, apply_substitutions(word), taps,
        prev, MAX_COUNT);
    clear();
    for (String w : r.words)
      suggestions[count++] = w;
    if (Character.isUpperCase(word.charAt(0)))
      capitalize_results(suggestions, count);
    autocorrect_ok = r.autocorrect;
    emoji_suggestion = query_emoji(apply_substitutions(word));
  }

  void query_next_words(String prev)
  {
    clear();
    for (String w : ranker().next_words(prev, MAX_COUNT))
      suggestions[count++] = w;
  }

  static final class CdictLexicon implements Ranker.Lexicon
  {
    final Cdict _dict;
    CdictLexicon(Cdict d) { _dict = d; }

    public int find(String word)
    {
      Cdict.Result r = _dict.find(word);
      return r.found ? r.index : -1;
    }

    public int[] completions(String prefix, int count)
    {
      return _dict.suffixes(_dict.find(prefix), count);
    }

    public int[] near(String word, int dist, int count)
    {
      return _dict.distance(word, dist, count);
    }

    public String word(int index) { return _dict.word(index); }
    public int freq(int index) { return _dict.freq(index); }
  }

  void clear()
  {
    autocorrect_ok = false;
    count = 0;
    for (int i = 0; i < MAX_COUNT; i++)
      suggestions[i] = null;
    emoji_suggestion = null;
  }

  int query_suggestions(String word)
  {
    Cdict dict = _config.current_dictionary;
    boolean first_char_upper = Character.isUpperCase(word.charAt(0));
    word = apply_substitutions(word);
    Cdict.Result r = dict.find(word);
    int i = 0;
    if (r.found)
      suggestions[i++] = dict.word(r.index);
    int[] suffixes = dict.suffixes(r, MAX_COUNT);
    // Disable distance search for small words
    int[] dist = (word.length() < 3 || i + 1 >= MAX_COUNT) ? NO_RESULTS :
      dict.distance(word, 1, MAX_COUNT);
    for (int j = 0; j < MAX_COUNT && i < MAX_COUNT; j++)
    {
      if (suffixes.length > j)
        suggestions[i++] = dict.word(suffixes[j]);
      if (dist.length > j && i < MAX_COUNT)
        suggestions[i++] = dict.word(dist[j]);
    }
    if (first_char_upper)
      capitalize_results(suggestions, i);
    emoji_suggestion = query_emoji(word); // word with substitutions applied
    count = i;
    return i;
  }

  static void capitalize_results(String[] s, int count)
  {
    for (int i = 0; i < count; i++)
      s[i] = s[i].substring(0, 1).toUpperCase() + s[i].substring(1);
  }

  String query_emoji(String word)
  {
    Cdict dict = _config.emoji_dictionary;
    // Disable emoji suggestion for short words
    if (dict == null || word.length() < 3)
      return null;
    Cdict.Result r = dict.find(word);
    if (r.found)
      return dict.word(r.index);
    int[] s = dict.suffixes(r, 1);
    if (s.length > 0)
      return dict.word(s[0]);
    return null;
  }

  /** Apply the same substitutions that were used when building the
      dictionaries to find word aliases. This catches missing diacritics for
      example. */
  String apply_substitutions(String w)
  {
    StringBuilder b = new StringBuilder(w);
    int len = w.length();
    for (int i = 0; i < len; i++)
    {
      char r =
        ComposeKey.transform_char(ComposeKeyData.substitutions, b.charAt(i));
      if (r != 0) b.setCharAt(i, r);
    }
    return b.toString();
  }

  static final int[] NO_RESULTS = new int[0];

  public static interface Callback
  {
    public void set_suggestions(Suggestions suggestions);
  }
}
