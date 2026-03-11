# Search Engine — UML Diagrams

---

## 1. Class Diagram

```
┌──────────────────────────────────┐
│           Document               │
├──────────────────────────────────┤
│  - id: String                    │
│  - title: String                 │
│  - content: String               │
├──────────────────────────────────┤
│  + getId(): String               │
│  + getTitle(): String            │
│  + getContent(): String          │
│  + toString(): String            │
└──────────────────────────────────┘


┌──────────────────────────────────────────┐
│           SearchResult                    │
│           «implements Comparable»         │
├──────────────────────────────────────────┤
│  - document: Document                     │
│  - score: double                          │
├──────────────────────────────────────────┤
│  + getDocument(): Document                │
│  + getScore(): double                     │
│  + compareTo(SearchResult): int           │
│  + toString(): String                     │
└──────────────────────────────────────────┘


┌──────────────────────────────────────────┐
│           Tokenizer                       │
├──────────────────────────────────────────┤
│  + tokenize(String): List<String>  «static»│
│    (lowercase, strip punctuation, split)  │
└──────────────────────────────────────────┘


┌──────────────────────────────────────────────────────┐
│                  InvertedIndex                         │
├──────────────────────────────────────────────────────┤
│  - index: Map<String, Map<String, Integer>>            │
│              word  →   { docId → frequency }           │
│  - totalDocuments: int                                 │
├──────────────────────────────────────────────────────┤
│  + addDocument(Document): void                         │
│  + getPostings(String word): Map<String, Integer>      │
│  + getDocumentFrequency(String word): int              │
│  + getTotalDocuments(): int                            │
└──────────────────────────────────────────────────────┘


          ┌────────────────────────────────────────────────────────┐
          │         «interface»                                     │
          │         RankingStrategy                                 │
          ├────────────────────────────────────────────────────────┤
          │  + score(String docId, List<String> queryTokens,        │
          │          InvertedIndex index): double                   │
          └───────────────────────┬────────────────────────────────┘
                                  │ implements
                    ┌─────────────┴─────────────┐
                    ▼                           ▼
    ┌───────────────────────┐    ┌──────────────────────────────┐
    │  TFRankingStrategy    │    │  TFIDFRankingStrategy        │
    ├───────────────────────┤    ├──────────────────────────────┤
    │  + score(): double    │    │  + score(): double           │
    │                       │    │                              │
    │  score = sum of       │    │  score = sum of              │
    │  keyword frequencies  │    │  TF × log(N / df)            │
    └───────────────────────┘    └──────────────────────────────┘


┌──────────────────────────────────────────────────────────────┐
│                       SearchEngine                            │
├──────────────────────────────────────────────────────────────┤
│  - documents: Map<String, Document>                           │
│  - index: InvertedIndex                                       │
│  - rankingStrategy: RankingStrategy                           │
├──────────────────────────────────────────────────────────────┤
│  + setRankingStrategy(RankingStrategy): void                  │
│  + addDocument(Document): void                                │
│  + search(String query): List<SearchResult>                   │
│  + getDocumentCount(): int                                    │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. Relationship Diagram

```
                    ┌──────────────┐
                    │ SearchEngine │
                    └──────┬───────┘
                           │
          ┌────────────────┼────────────────┐
          │ has-a          │ has-a           │ has-a
          ▼                ▼                 ▼
 ┌─────────────────┐ ┌──────────────┐ ┌──────────────────┐
 │ InvertedIndex   │ │  Document    │ │ RankingStrategy  │
 │                 │ │  (Map)       │ │  «interface»     │
 │ word → {doc:f}  │ └──────────────┘ └────────┬─────────┘
 └────────┬────────┘                           │
          │ uses                     implements│
          ▼                         ┌──────────┴──────────┐
 ┌─────────────────┐               ▼                      ▼
 │   Tokenizer     │    ┌────────────────┐    ┌────────────────────┐
 │   (static)      │    │ TFRanking      │    │ TFIDFRanking       │
 └─────────────────┘    │ Strategy       │    │ Strategy           │
                        └────────────────┘    └────────────────────┘

                     search() returns:
                    ┌──────────────────┐
                    │  SearchResult    │
                    │  - document      │──→ Document
                    │  - score         │
                    └──────────────────┘
```

---

## 3. Sequence Diagram — addDocument (Indexing)

```
 Demo         SearchEngine      InvertedIndex       Tokenizer
  │                │                  │                  │
  │ addDocument(d1)│                  │                  │
  │───────────────→│                  │                  │
  │                │  store in map    │                  │
  │                │                  │                  │
  │                │  addDocument(d1) │                  │
  │                │─────────────────→│                  │
  │                │                  │  tokenize(content)│
  │                │                  │─────────────────→│
  │                │                  │  ["java","is",...] │
  │                │                  │←─────────────────│
  │                │                  │                  │
  │                │                  │  for each token: │
  │                │                  │  index[token]    │
  │                │                  │   [d1] += 1      │
  │                │                  │                  │
  │                │       void       │                  │
  │                │←─────────────────│                  │
  │      void      │                  │                  │
  │←───────────────│                  │                  │
```

---

## 4. Sequence Diagram — search (Query)

```
 Demo         SearchEngine      Tokenizer      InvertedIndex    RankingStrategy
  │                │                │                │                │
  │ search("java") │                │                │                │
  │───────────────→│                │                │                │
  │                │ tokenize(query)│                │                │
  │                │───────────────→│                │                │
  │                │  ["java"]      │                │                │
  │                │←───────────────│                │                │
  │                │                │                │                │
  │                │ getPostings("java")             │                │
  │                │────────────────────────────────→│                │
  │                │  {d1: 3, d4: 2}                 │                │
  │                │←────────────────────────────────│                │
  │                │                │                │                │
  │                │ candidates = {d1, d4}           │                │
  │                │                │                │                │
  │                │ score(d1, ["java"], index)       │                │
  │                │─────────────────────────────────────────────────→│
  │                │                                        score=3.0│
  │                │←─────────────────────────────────────────────────│
  │                │                │                │                │
  │                │ score(d4, ["java"], index)       │                │
  │                │─────────────────────────────────────────────────→│
  │                │                                        score=2.0│
  │                │←─────────────────────────────────────────────────│
  │                │                │                │                │
  │                │ sort desc: [d1(3.0), d4(2.0)]   │                │
  │                │                │                │                │
  │ List<Result>   │                │                │                │
  │←───────────────│                │                │                │
```

---

## 5. Strategy Pattern — Zoomed In

```
                        ┌──────────────────────┐
                        │    SearchEngine       │
                        ├──────────────────────┤
                        │                      │
                        │  - rankingStrategy ──────┐
                        │                      │   │
                        └──────────────────────┘   │
                                                   │ uses
                                                   ▼
                         ┌──────────────────────────────────────────┐
                         │  «interface»                             │
                         │  RankingStrategy                         │
                         ├──────────────────────────────────────────┤
                         │  + score(docId, queryTokens, index)      │
                         │              : double                    │
                         └──────────────────┬───────────────────────┘
                                            │
                                  implements│
                         ┌──────────────────┴───────────────────────┐
                         │                                          │
                         ▼                                          ▼
          ┌───────────────────────────┐          ┌───────────────────────────┐
          │  TFRankingStrategy        │          │  TFIDFRankingStrategy     │
          ├───────────────────────────┤          ├───────────────────────────┤
          │                           │          │                           │
          │  score = sum of keyword   │          │  score = sum of           │
          │  frequencies in doc       │          │  TF × log(N / df)         │
          │                           │          │                           │
          │  "java" 3× in d1 → 3.0   │          │  "java" rare → high IDF   │
          │                           │          │  "the" common → IDF ≈ 0   │
          └───────────────────────────┘          └───────────────────────────┘

  Swap:  engine.setRankingStrategy(new TFIDFRankingStrategy());
```

---

## 6. Inverted Index — Data Structure Diagram

```
  Documents indexed:
    d1: "Java is great. Java is powerful."
    d2: "Python is used in data science."
    d4: "Java and Python are popular."

  Inverted Index (Map<String, Map<String, Integer>>):

  ┌────────────┬─────────────────────────────┐
  │   Word     │   Postings {docId: freq}    │
  ├────────────┼─────────────────────────────┤
  │  "java"    │  { d1: 2,  d4: 1 }         │
  │  "is"      │  { d1: 2,  d2: 1 }         │
  │  "great"   │  { d1: 1 }                 │
  │  "powerful" │  { d1: 1 }                 │
  │  "python"  │  { d2: 1,  d4: 1 }         │
  │  "used"    │  { d2: 1 }                 │
  │  "data"    │  { d2: 1 }                 │
  │  "science" │  { d2: 1 }                 │
  │  "and"     │  { d4: 1 }                 │
  │  "are"     │  { d4: 1 }                 │
  │  "popular" │  { d4: 1 }                 │
  └────────────┴─────────────────────────────┘

  Search "java":
    → lookup index["java"] → { d1: 2, d4: 1 }
    → O(1) — no document scanning needed
```
