# Part II — Low-Level Design

The LLD is the single-machine search engine — what the repo's
`Design Search Engine/` folder implements. Two structures: the
inverted index (term → postings list) and the ranking strategy.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Index documents; query with multi-term
   strings; return ranked top-K.
2. **Nouns.** `Document`, `Tokenizer`, `Term`, `Posting`,
   `PostingsList`, `InvertedIndex`, `RankingStrategy`,
   `SearchEngine`, `SearchResult`.
3. **Behaviors.** `engine.addDocument(doc)`, `engine.search(query)`.
4. **Pattern.** **Strategy** for ranking (TF, TF-IDF, BM25).
5. **API.** Above + `setRankingStrategy`.
6. **Hard part.** **Postings list intersection** for multi-term
   queries; ranking compares scores across candidates.

## Chapter 6 — The class diagram

```text
                ┌────────────────────────────┐
                │ SearchEngine                │
                │  documents: Map<id, Doc>   │
                │  index: InvertedIndex      │
                │  rankingStrategy           │
                │  ──────────                │
                │  addDocument(doc)           │
                │  search(query)              │
                └──────────────┬─────────────┘
                                │
       ┌────────────────────────┼─────────────────────┐
       ▼                         ▼                     ▼
   ┌────────┐            ┌──────────────────┐   ┌────────────────┐
   │ Document│            │ InvertedIndex   │   │ RankingStrategy│
   │ id, text│            │ Map<term, list> │   │   score(doc,    │
   │ fields  │            │  addDocument()   │   │   query, index) │
   └────────┘            │  getPostings()   │   └────────────────┘
                          └─────────┬────────┘            │
                                    │                     ├── TFRanking
                                    ▼                     ├── TFIDFRanking
                                                          └── BM25Ranking
                          ┌──────────────────┐
                          │ Tokenizer        │
                          │  tokenize(text)   │
                          │  (lower, stop,    │
                          │   stem)           │
                          └──────────────────┘

                          ┌──────────────────┐
                          │ Posting           │
                          │  docId, tf,       │
                          │  positions[]      │
                          └──────────────────┘
```

**Reading the diagram.** Three core structures:

- **`SearchEngine`** is the facade.
- **`InvertedIndex`** is the data structure mapping each term to
  its postings list.
- **`RankingStrategy`** is the swappable scorer.

The signature pattern is **Strategy for ranking**. The signature
hard part is **multi-term intersection + scoring** in milliseconds.

## Chapter 7 — Code walkthrough

### 7.1 The `Tokenizer`

```java
public class Tokenizer {
    private static final Set<String> STOPWORDS = Set.of(
        "the", "a", "an", "and", "or", "of", "in", "to", "is", "are"
    );

    public static List<String> tokenize(String text) {
        if (text == null) return Collections.emptyList();
        return Arrays.stream(text.toLowerCase().split("\\s+"))
            .map(t -> t.replaceAll("[^a-z0-9]", ""))
            .filter(t -> !t.isEmpty())
            .filter(t -> !STOPWORDS.contains(t))
            .toList();
    }
}
```

**Three notes:**
1. **Lowercase first** so case doesn't fragment terms.
2. **Strip punctuation** so "book." and "book" share a term.
3. **Stopwords removed** — common words bloat the index without
   adding selectivity.

Production tokenizers also do **stemming** (run → run; running →
run; ran → run) and **language-specific** rules. Our LLD's simple
version captures the essential idea.

### 7.2 The `Posting`

```java
public class Posting {
    private final String docId;
    private int tf;                    // term frequency in doc
    private final List<Integer> positions = new ArrayList<>();

    public void addPosition(int position) {
        positions.add(position);
        tf++;
    }
}
```

Each `(term, doc)` posting carries:
- **`tf`**: how many times the term appears in the document (for
  scoring).
- **`positions`**: where in the document (for phrase queries).

### 7.3 The `InvertedIndex`

```java
public class InvertedIndex {
    private final Map<String, Map<String, Posting>> index = new HashMap<>();
    private int documentCount = 0;

    public void addDocument(Document doc) {
        documentCount++;
        List<String> tokens = Tokenizer.tokenize(doc.getText());
        for (int pos = 0; pos < tokens.size(); pos++) {
            String term = tokens.get(pos);
            Map<String, Posting> postings = index.computeIfAbsent(
                term, k -> new HashMap<>());
            Posting p = postings.computeIfAbsent(
                doc.getId(), k -> new Posting(doc.getId()));
            p.addPosition(pos);
        }
    }

    public Map<String, Posting> getPostings(String term) {
        return index.getOrDefault(term, Collections.emptyMap());
    }
}
```

**Two-level map**: `term → docId → Posting`. The outer key (term)
gets you to the postings list; the inner map's keys are the
doc IDs.

In production, postings lists are **sorted by docId** so that
multi-list intersection is a merge-walk in linear time.

### 7.4 The `RankingStrategy`

```java
public interface RankingStrategy {
    double score(String docId, List<String> queryTokens, InvertedIndex index);
}

public class TFRanking implements RankingStrategy {
    public double score(String docId, List<String> queryTokens,
                         InvertedIndex index) {
        double score = 0;
        for (String term : queryTokens) {
            Posting p = index.getPostings(term).get(docId);
            if (p != null) score += p.getTf();
        }
        return score;
    }
}

public class TFIDFRanking implements RankingStrategy {
    public double score(String docId, List<String> queryTokens,
                         InvertedIndex index) {
        double score = 0;
        int N = index.getDocumentCount();
        for (String term : queryTokens) {
            Map<String, Posting> postings = index.getPostings(term);
            Posting p = postings.get(docId);
            if (p == null) continue;
            int df = postings.size();
            double idf = Math.log((double) N / df);
            score += p.getTf() * idf;
        }
        return score;
    }
}
```

**TF-IDF** is the canonical IR scoring function:
- **TF** = how often the term appears in this doc.
- **IDF** = inverse document frequency = `log(N / df)`. Rare
  terms (low `df`) get high weight.

**BM25** is the modern refinement (saturating TF + length
normalization); production uses BM25.

### 7.5 The `SearchEngine.search`

```java
public List<SearchResult> search(String query) {
    List<String> tokens = Tokenizer.tokenize(query);
    if (tokens.isEmpty()) return Collections.emptyList();

    // Step 1: Collect candidate documents — UNION of all term postings.
    Set<String> candidates = new HashSet<>();
    for (String term : tokens) {
        candidates.addAll(index.getPostings(term).keySet());
    }

    // Step 2: Score each candidate and build results.
    List<SearchResult> results = candidates.stream()
        .map(docId -> new SearchResult(
            documents.get(docId),
            rankingStrategy.score(docId, tokens, index)))
        .filter(r -> r.getScore() > 0)
        .sorted()                             // sort by score desc
        .collect(Collectors.toList());

    return results;
}
```

**Three observations:**

1. **Union (OR), not intersection (AND).** Returns any doc
   matching any term; ranking pushes intersections higher (they
   match more terms).
2. **Score-then-sort.** O(C log C) where C is candidate count.
3. **No pagination** in the LLD; production adds cursor-based
   pagination (chapter 17 of the HLD).

For an **AND** query, we'd intersect the postings lists first:
sort each list by docId, walk all at once, advancing pointers.

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Indexing while searching | Single thread; or copy-on-write | Immutable segments; readers see consistent view |
| Two threads adding same doc | `synchronized addDocument` (or accept rare overlap) | Per-shard single writer |
| Doc deletion during search | Mark deleted; filter at query time | Tombstones in segments; merge cleans |

The LLD is typically single-threaded for indexing; HLD uses
**immutable segments + tombstones for deletes**, which makes
concurrent reads + writes trivially safe.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| HashMap-based postings | Easy to implement | No efficient on-disk format |
| Strategy for ranking | New rankers drop in | One interface |
| Union over intersection | Tolerant to typos / partial matches | Larger candidate set |
| Score-then-sort | Simple | O(C log C); production uses heaps |
| In-memory only | Fast | Lost on restart; HLD persists |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **Three structures.** Document, InvertedIndex (term→postings),
   PostingsList.
2. **Tokenize → index → search → score → sort.**
3. **Strategy pattern** for ranking (TF → TF-IDF → BM25).
4. **Postings sorted by docId** in production — merge-walk for
   intersection.
5. **Hard part:** multi-term intersection + scoring. Strategy
   handles ranking; postings layout handles fast intersection.

The LLD's data structures survive to HLD verbatim. The single
HashMap becomes per-shard segment files; the in-process search
becomes scatter-gather across shards.
