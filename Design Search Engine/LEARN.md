# Search Engine — How to Never Forget It

---

## The One Sentence

**Index documents into a word-to-document map, then search by looking up words and ranking matches by frequency.**

That's the entire system.

---

## Start from Real Life — Not Code

Imagine the **index at the back of a textbook**:

```
Textbook Index:
  "algorithm"  → pages 12, 45, 89
  "binary"     → pages 23, 45
  "sorting"    → pages 12, 67, 89, 102
```

You don't read the whole book to find "algorithm" — you flip to the index, find the word, jump to the pages.

**That's an Inverted Index.** Replace "pages" with "documents" and you have a search engine.

```
The textbook index    → InvertedIndex (word → {doc: frequency})
Each page             → Document (id, title, content)
Your eyeballs reading → Tokenizer (lowercase, strip punctuation)
"Which page is best?" → RankingStrategy (TF or TF-IDF)
The librarian          → SearchEngine (orchestrates everything)
```

**Memory hook:** Think "textbook index" — that's literally what an inverted index is.

---

## The Only Data Structure You Need to Remember

Everything in this design revolves around ONE map:

```
word → { docId → frequency }

"java"   → { d1: 3, d4: 2 }
"python" → { d2: 2, d4: 1, d5: 1 }
"data"   → { d2: 2, d4: 1 }
```

**Indexing** = filling this map.
**Searching** = looking up words in this map.
**Ranking** = using the frequency numbers to sort results.

If you remember nothing else, remember this map.

---

## Two Operations — That's It

### 1. Index (happens once, upfront)

```
Document: "Java is great. Java is powerful."
                    │
                    ▼
            Tokenizer.tokenize()
                    │
                    ▼
        ["java", "is", "great", "java", "is", "powerful"]
                    │
                    ▼
        InvertedIndex updates:
          "java"     → { d1: 2 }      ← appears twice
          "is"       → { d1: 2 }
          "great"    → { d1: 1 }
          "powerful" → { d1: 1 }
```

### 2. Search (happens many times, must be fast)

```
Query: "java"
    │
    ▼
  Tokenize → ["java"]
    │
    ▼
  Lookup index: "java" → { d1: 3, d4: 2 }
    │
    ▼
  Score each: d1 = 3.0, d4 = 2.0
    │
    ▼
  Sort descending → [d1 (3.0), d4 (2.0)]
```

**Why is search fast?** HashMap lookup = O(1). No scanning documents.

---

## The One Pattern — Strategy for Ranking

Ask yourself: **"What varies independently?"**

The search logic stays the same. The **ranking formula** changes.

### TF (Term Frequency) — the simple one

```
score = how many times the keyword appears in this doc

"java" appears 3 times in d1 → score = 3
"java" appears 2 times in d4 → score = 2
```

### TF-IDF — the smart one

```
score = TF × IDF

TF  = frequency in this doc (same as above)
IDF = log(totalDocs / docsContainingThisWord)
```

**Why IDF?** It penalizes common words.

```
"the" appears in ALL 5 docs → IDF = log(5/5) = 0 → contributes NOTHING
"quantum" appears in 1 doc  → IDF = log(5/1) = 1.6 → HIGH contribution
```

**Memory hook:** TF asks "how often?" TF-IDF asks "how often AND how special?"

Both implement the same interface:

```java
interface RankingStrategy {
    double score(String docId, List<String> queryTokens, InvertedIndex index);
}
```

Swap with one line:

```java
engine.setRankingStrategy(new TFIDFRankingStrategy());
```

---

## How to Reproduce This in an Interview (4 steps)

```
1. What is the CORE DATA STRUCTURE?
   → Inverted Index: word → {docId → frequency}
   → This is the map that makes search O(1)

2. What needs to be NORMALIZED?
   → Text → Tokenizer (lowercase, strip punctuation, split)
   → Same tokenizer for indexing AND searching

3. What VARIES independently?
   → Ranking algorithm → Strategy Pattern
   → TF = frequency count, TF-IDF = frequency × rarity

4. Who ORCHESTRATES?
   → SearchEngine: addDocument() builds index, search() queries + ranks
```

---

## Quick-fire: If the Interviewer Asks...

| Question | Answer |
|---|---|
| "What data structure does a search engine use?" | Inverted Index — maps each word to the set of documents (with frequency) that contain it. |
| "Why inverted?" | Normal = doc → words. Inverted = word → docs. Inverted is optimized for lookup. |
| "How is search O(1)?" | Query word is a HashMap key. Lookup is constant time regardless of document count. |
| "How do you handle case sensitivity?" | Tokenizer lowercases everything — both at index time and query time. |
| "What's the difference between TF and TF-IDF?" | TF = raw frequency. TF-IDF = frequency × rarity. TF-IDF penalizes common words like "the" and rewards rare words like "quantum". |
| "How do you add a new ranking algorithm?" | Implement `RankingStrategy` interface. One new class, zero changes to SearchEngine. |
| "What if a query has multiple keywords?" | Union all candidate docs from each keyword, then score each candidate against ALL keywords, sort by total score. |
| "How do you handle punctuation?" | Tokenizer strips non-alphanumeric characters before splitting. |
