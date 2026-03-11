# Search Engine — LLD Walkthrough

---

## Step 1: Start with what we're building

Before jumping into classes, look at a real search session:

```
Index 5 documents about programming languages.

Search: "java"
  → 3.0  [d1] Introduction to Java      (mentions "java" 3 times)
  → 2.0  [d4] Java vs Python            (mentions "java" 2 times)

Search: "python data science"
  → 5.0  [d2] Python for Data Science   (matches multiple keywords)
  → 4.0  [d4] Java vs Python
  → 1.0  [d5] Machine Learning Basics

Search: "rust"
  → No results found.
```

Ask yourself — **what entities do you see?**

A **Document** with content. An **Index** that maps words to documents. A **Ranking** algorithm that scores results. A **Search Engine** that ties it all together.

**What's the key data structure?** The **Inverted Index** — the same structure Google uses at its core.

```
Normal:    document → [word1, word2, word3]        (slow to search)
Inverted:  word → {doc1: 3, doc2: 1, doc4: 2}      (instant lookup!)
```

This gives us our first design clue.

---

## Step 2: The Inverted Index — The Heart of Every Search Engine

**Problem:** If you have 1 million documents and search for "java", you'd have to scan every document's content. That's O(N × M) — way too slow.

**Solution:** Build an index ONCE, search FAST forever.

```
After indexing "Java is great. Java is powerful." in doc1
and "Java and Python" in doc4:

  "java"     → { doc1: 2, doc4: 1 }
  "is"       → { doc1: 2 }
  "great"    → { doc1: 1 }
  "powerful" → { doc1: 1 }
  "and"      → { doc4: 1 }
  "python"   → { doc4: 1 }
```

Now searching "java" is just a HashMap lookup — O(1).

```java
class InvertedIndex {
    // word → { docId → frequency }
    private final Map<String, Map<String, Integer>> index;

    void addDocument(Document doc) {
        List<String> tokens = Tokenizer.tokenize(doc.getContent());
        for (String token : tokens) {
            index.computeIfAbsent(token, k -> new HashMap<>())
                 .merge(doc.getId(), 1, Integer::sum);
        }
    }

    Map<String, Integer> getPostings(String word) {
        return index.getOrDefault(word.toLowerCase(), Collections.emptyMap());
    }
}
```

**Why store frequency, not just presence?** Because ranking needs it — a doc mentioning "java" 5 times is more relevant than one mentioning it once.

---

## Step 3: The Tokenizer — Normalizing Text

Before indexing or searching, text must be normalized:

```
"Java is GREAT!"  →  ["java", "is", "great"]
```

```java
class Tokenizer {
    static List<String> tokenize(String text) {
        return text.toLowerCase()
                   .replaceAll("[^a-z0-9\\s]", "")   // strip punctuation
                   .split("\\s+");                     // split on whitespace
    }
}
```

**Why lowercase?** So searching "Java", "java", and "JAVA" all find the same results. Case-insensitive search for free.

---

## Step 4: The Ranking Problem — Strategy Pattern

Now we have matching documents. But **in what order** do we show them?

**Naive approach:** Just return all matches in any order:

```java
// DON'T do this
List<Document> search(String query) {
    return allDocsThatContainTheWord;
    // no ranking = useless results
}
```

**Better:** Rank them. But ranking **varies**:

| Strategy | Formula | When to use |
|---|---|---|
| **TF** (Term Frequency) | count of keyword in doc | Simple, fast |
| **TF-IDF** | TF × log(totalDocs / docsWithWord) | Penalizes common words |
| (future) BM25 | advanced TF-IDF with length normalization | Production search |

**Naive approach:** Put `if (strategy == TFIDF)` checks inside search:

```java
// DON'T do this
if (useTFIDF) { score = tf * idf; }
else { score = tf; }
// every new ranking model = modify this method
```

**Better approach — Strategy Pattern:**

```
   RankingStrategy (interface)
       │  score(docId, queryTokens, index) → double
       │
       ├── TFRankingStrategy       ← sum of keyword frequencies
       └── TFIDFRankingStrategy    ← TF × log(N / df) per keyword
```

TF ranking — simple frequency count:

```java
class TFRankingStrategy implements RankingStrategy {
    public double score(String docId, List<String> queryTokens, InvertedIndex index) {
        double total = 0;
        for (String token : queryTokens) {
            total += index.getPostings(token).getOrDefault(docId, 0);
        }
        return total;
    }
}
```

TF-IDF — penalizes common words, rewards rare ones:

```java
class TFIDFRankingStrategy implements RankingStrategy {
    public double score(String docId, List<String> queryTokens, InvertedIndex index) {
        double total = 0;
        for (String token : queryTokens) {
            int tf = index.getPostings(token).getOrDefault(docId, 0);
            int df = index.getDocumentFrequency(token);
            double idf = Math.log((double) totalDocs / df);
            total += tf * idf;
        }
        return total;
    }
}
```

**Key insight:** "the" appears in every document → df = totalDocs → IDF = log(1) = 0 → contributes nothing to score. "quantum" appears in 1 document → IDF = log(5/1) = 1.6 → high contribution. **TF-IDF naturally filters out noise words.**

The engine just calls:

```java
double score = rankingStrategy.score(docId, queryTokens, index);
```

Swap at runtime:

```java
engine.setRankingStrategy(new TFIDFRankingStrategy());
```

---

## Step 5: The Orchestrator — SearchEngine

Ties everything together: index + strategy + query execution.

```java
class SearchEngine {
    private final Map<String, Document> documents;
    private final InvertedIndex index;
    private RankingStrategy rankingStrategy;
```

### `addDocument()` — index a document

```
1. Store document in documents map
2. Tokenize content → ["java", "is", "popular", ...]
3. Feed tokens to InvertedIndex → updates word → {docId: freq} mapping
```

### `search(query)` — find and rank

```
1. Tokenize query → ["python", "data", "science"]
2. For each token, get candidate doc IDs from inverted index
3. Union all candidates into a set
4. Score each candidate using rankingStrategy
5. Sort by score descending
6. Return List<SearchResult>
```

```java
List<SearchResult> search(String query) {
    List<String> queryTokens = Tokenizer.tokenize(query);

    // Collect all candidate doc IDs
    Set<String> candidateIds = new HashSet<>();
    for (String token : queryTokens) {
        candidateIds.addAll(index.getPostings(token).keySet());
    }

    // Score, filter, sort
    return candidateIds.stream()
            .map(id -> new SearchResult(documents.get(id),
                    rankingStrategy.score(id, queryTokens, index)))
            .filter(r -> r.getScore() > 0)
            .sorted()        // SearchResult implements Comparable (desc by score)
            .collect(Collectors.toList());
}
```

---

## Step 6: How it all connects

```
User searches: "python data science"
                │
                ▼
┌──────────────────────────────────┐
│  SearchEngine.search()           │
│                                  │
│  1. Tokenizer.tokenize(query)    │──→ ["python", "data", "science"]
│                                  │
│  2. For each token, lookup index │
│     "python"  → {d2, d4, d5}    │
│     "data"    → {d2, d4}        │
│     "science" → {d2, d4}        │
│                                  │
│  3. Union candidates = {d2,d4,d5}│
└──────────────┬───────────────────┘
               │
               ▼
┌──────────────────────────────────┐
│  RankingStrategy.score()         │
│                                  │
│  d2: python=1 + data=2 + science=2 = 5.0
│  d4: python=1 + data=1 + science=1 = 3.0  (wait, actually...)
│  d5: python=1 + data=0 + science=0 = 1.0
└──────────────┬───────────────────┘
               │
               ▼
┌──────────────────────────────────┐
│  Sort descending by score        │
│                                  │
│  5.0  [d2] Python for Data Science
│  4.0  [d4] Java vs Python
│  1.0  [d5] Machine Learning Basics
└──────────────────────────────────┘
```

---

## Summary: The pattern and WHY

| Pattern | Problem it solves | Where |
|---|---|---|
| **Strategy** | Ranking algorithms vary; must be swappable without touching search logic | `RankingStrategy` → `TF` / `TF-IDF` |
| **Inverted Index** | Full-text scan is O(N×M); need O(1) keyword lookup | `InvertedIndex` — word → {docId: freq} |

## The mental model to reach this design

1. **What is the CORE DATA STRUCTURE?** → Inverted Index (word → documents)
2. **What needs to be NORMALIZED?** → Text → Tokenizer (lowercase, strip punctuation)
3. **What VARIES independently?** → Ranking algorithm → Strategy Pattern
4. **What wraps the result?** → SearchResult (document + score, sortable)
5. **Who ORCHESTRATES?** → SearchEngine (index + strategy + query)

---

## File Structure

```
Design Search Engine/
├── Document.java              ← entity: id, title, content
├── SearchResult.java          ← document + score (Comparable, desc)
├── Tokenizer.java             ← lowercase, strip punctuation, split
├── InvertedIndex.java         ← word → {docId → frequency} mapping
├── RankingStrategy.java       ← strategy interface
├── TFRankingStrategy.java     ← score = sum of keyword frequencies
├── TFIDFRankingStrategy.java  ← score = sum of TF × IDF per keyword
├── SearchEngine.java          ← orchestrator: addDocument, search
└── SearchEngineDemo.java      ← demo with 5 documents, 6 test cases
```
