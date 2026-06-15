# Part II — Low-Level Design

The LLD is a single-process trie that answers `searchPrefix(prefix,
k)` in O(prefix length) time using precomputed top-K at every node.
The repo's `Design Search Autocomplete System/` folder is what
this chapter walks.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Trie of phrases with frequency. Returns
   top-K suggestions for any prefix.
2. **Nouns.** `Trie`, `TrieNode`, `AutocompleteService`,
   `Suggestion`, `RankingStrategy`.
3. **Behaviors.** `service.addPhrase(phrase)`,
   `service.recordSearch(phrase)`,
   `service.getSuggestions(prefix, k)`.
4. **Pattern.** **Strategy** for ranking (by-frequency, blended,
   personalized).
5. **API.** Above; plus a builder that batch-loads phrases.
6. **Hard part.** Returning top-K in O(prefix) — not O(matches log
   K) — using **precomputed top-K at every node**.

## Chapter 6 — The class diagram

```text
                ┌─────────────────────────────┐
                │ AutocompleteService          │
                │  trie: Trie                  │
                │  freq: Map<phrase, count>    │
                │  rankingStrategy             │
                │  ──────────────              │
                │  addPhrase(phrase)           │
                │  recordSearch(phrase)        │
                │  getSuggestions(prefix, k)   │
                └────────────┬─────────────────┘
                              │ owns
                              ▼
                ┌─────────────────────────────┐
                │ Trie                         │
                │  root: TrieNode              │
                │  insert(phrase)              │
                │  searchPrefix(prefix, k)     │
                │  rebuildTopK()               │
                └────────────┬─────────────────┘
                              │ owns
                              ▼
                ┌─────────────────────────────┐
                │ TrieNode                     │
                │  ch: char                    │
                │  children: Map<char, Node>   │
                │  word: String? (full phrase) │
                │  isEnd: bool                 │
                │  topK: List<Suggestion>      │ ← THE TRICK
                └─────────────────────────────┘
```

**Reading the diagram.** Three classes, simple ownership chain:

- **`AutocompleteService`** is the facade — accepts phrases, records
  searches, returns suggestions.
- **`Trie`** is the data structure — root pointer + insertion and
  prefix search.
- **`TrieNode`** is the node — its critical innovation is the
  precomputed `topK` field. **The query reads this directly** without
  walking the subtree.

The whole design's signature feature is the `topK` field. Without
it, "find top 10 of all words starting with `s`" is a subtree walk
over potentially millions of nodes. With it, the answer is right
there at the `s` node.

## Chapter 7 — Code walkthrough

### 7.1 The `TrieNode`

```java
public class TrieNode {
    char ch;
    Map<Character, TrieNode> children = new HashMap<>();
    boolean isEnd;
    String word;                          // full phrase if isEnd
    int frequency;                        // how many times this phrase searched
    List<Suggestion> topK;                // precomputed top-K phrases under this node
    static final int K = 10;
}
```

**Three things to call out:**

1. **`children` is a `HashMap`**. For Unicode (multi-language)
   support, we use a HashMap, not a 26-element array. Arrays work
   for English-only.
2. **`word` is stored at end nodes only**, saving the reconstruction
   walk. Optional optimization.
3. **`topK` is a `List<Suggestion>`**, *sorted* by score
   descending. Index 0 is the best suggestion under this node.

### 7.2 Insertion

```java
public void insert(String phrase, int freq) {
    TrieNode node = root;
    for (char c : phrase.toLowerCase().toCharArray()) {
        node = node.children.computeIfAbsent(c, k -> new TrieNode(k));
    }
    node.isEnd = true;
    node.word = phrase.toLowerCase();
    node.frequency = freq;
}
```

Walks down the trie creating nodes as needed; marks the last node
as an end and stores the frequency. **Does NOT update `topK` yet**
— that's the batch rebuild's job.

### 7.3 The `searchPrefix` (the hot path)

```java
public List<String> searchPrefix(String prefix, int k) {
    TrieNode node = root;
    for (char c : prefix.toLowerCase().toCharArray()) {
        TrieNode next = node.children.get(c);
        if (next == null) return Collections.emptyList();
        node = next;
    }
    // Read precomputed top-K directly.
    List<Suggestion> topK = node.topK;
    if (topK == null) return Collections.emptyList();
    return topK.stream().limit(k).map(s -> s.word).toList();
}
```

**Three observations:**

1. **Time is O(prefix.length).** Walk down the trie, return the
   precomputed list. No allocation, no merging, no scanning.
2. **For k < K**, take a sublist. We always precompute K (e.g., 10);
   if the caller asks for 5, we trim.
3. **A missing prefix** returns empty immediately. No errors.

### 7.4 The batch rebuild

The `rebuildTopK` is the cost we pay for fast reads:

```java
public void rebuildTopK() {
    rebuildTopKHelper(root);
}

private List<Suggestion> rebuildTopKHelper(TrieNode node) {
    List<Suggestion> candidates = new ArrayList<>();
    // This node's own word, if any.
    if (node.isEnd) {
        candidates.add(new Suggestion(node.word, node.frequency));
    }
    // Recurse into children, collecting their top-K.
    for (TrieNode child : node.children.values()) {
        candidates.addAll(rebuildTopKHelper(child));
    }
    // Pick the top K from the candidates.
    candidates.sort((a, b) -> Integer.compare(b.score, a.score));
    node.topK = candidates.subList(0, Math.min(K, candidates.size()));
    return node.topK;
}
```

**What's happening:**
- **Post-order traversal.** Compute children's top-K first; merge.
- **Each node returns its top-K** to its parent. Parent merges all
  children's top-K plus its own word.
- **Time: O(N × K)** where N is total nodes. For 1B nodes × K=10
  = ~10B operations. A few minutes on a single thread; distributed
  in HLD.

**Why this is acceptable:** rebuilds happen every 10 minutes, not
on every keystroke. We trade build cost for query cost.

## Chapter 8 — Frequency tracking

Each time a user actually searches a phrase (not just types into
the box), we increment its frequency. The repo's design:

```java
public class AutocompleteService {
    private final Map<String, Integer> wordFrequency = new ConcurrentHashMap<>();
    private final Trie trie;

    public void addWord(String word) {
        trie.insert(word, 0);
        wordFrequency.putIfAbsent(word.toLowerCase(), 0);
    }

    public void recordSelection(String word) {
        wordFrequency.merge(word.toLowerCase(), 1, Integer::sum);
    }

    public List<String> getSuggestions(String prefix, int maxResults) {
        return trie.searchPrefix(prefix, maxResults);
    }
}
```

**Notice the separation:**

- `trie` stores phrases.
- `wordFrequency` stores counts.
- `recordSelection` updates counts (atomic via `ConcurrentHashMap.merge`).
- `rebuildTopK` (called periodically) reads `wordFrequency` to
  rank.

This separation is why we can rebuild the trie's `topK` without
losing in-flight frequency updates.

## Chapter 9 — Concurrency

| Race | Fix |
|---|---|
| Two threads inserting same phrase | `computeIfAbsent` in `children` map + `wordFrequency.putIfAbsent` |
| Concurrent frequency increment | `ConcurrentHashMap.merge` is atomic |
| Read during rebuild | Rebuild produces a NEW topK list; assignment is atomic in Java |
| Read of partially-built topK during rebuild | Avoided by **blue/green swap** (HLD) or by accepting a moment of staleness |

The LLD assumes:
- Reads can see slightly stale `topK` during a rebuild (one trie's
  state is mid-update).
- The rebuild assigns a complete new `topK` to each node.

For a stronger guarantee, the HLD does **blue/green** — build a
new trie, atomically swap the serving pointer.

## Chapter 10 — Ranking

The repo uses pure frequency. Production blends:

```java
public class BlendedRanking implements RankingStrategy {
    private static final double DECAY = 0.95;  // per hour

    public double score(String phrase, long now) {
        Stats s = stats.get(phrase);
        double ageHours = (now - s.lastSeen) / 3_600_000.0;
        double recencyFactor = Math.pow(DECAY, ageHours);
        return s.frequency * recencyFactor + s.qualityScore;
    }
}
```

Three factors:
- **Frequency** — how often this phrase is searched overall.
- **Recency decay** — exponentially decay older counts.
- **Quality score** — penalize profanity, demote spam, boost
  curated topics.

A production ranker can also be a learned model; we abstract it
behind the strategy.

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `topK` at every node | O(prefix) reads | Build is O(N × K) |
| HashMap children | Unicode support | Slower than array for English-only |
| Separate frequency map | Atomic increments; clean | Two structures to keep aligned |
| Batch rebuild | Simple; cache-friendly | Stale by up to 10 min |
| Blue/green swap (HLD) | Atomic visibility | Memory for two tries |

## Chapter 12 — Wrap-up

Five things on the whiteboard:

1. **Three classes.** AutocompleteService, Trie, TrieNode.
2. **Precomputed `topK` at every node** — the design's whole trick.
3. **`searchPrefix` is O(prefix length)**, not O(matches).
4. **`Frequency` lives in a separate concurrent map** — atomic
   updates; rebuild reads it.
5. **Hard part:** O(prefix) reads. Solved by precomputing top-K.

The LLD's structure survives to HLD verbatim. The `Trie` becomes a
*range-sharded* set of sub-tries; the batch rebuild becomes a
distributed streaming pipeline; the blue/green swap becomes a
distributed atomic cutover. Same shape.
