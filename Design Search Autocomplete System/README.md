# Search Autocomplete System - Low Level Design

## Overview
This is a Low Level Design (LLD) implementation of a Search Autocomplete System that provides real-time suggestions as users type. The system uses a **Trie (Prefix Tree)** data structure for efficient prefix matching.

## Components

### 1. **TrieNode.java**
- Represents a single node in the Trie data structure
- **Fields:**
  - `character`: The character stored at this node
  - `children`: Map of child nodes (next characters)
  - `isEndOfWord`: Boolean flag indicating if this node marks the end of a word
  - `word`: The complete word stored at end nodes

### 2. **Trie.java**
- Core data structure for prefix matching
- **Key Methods:**
  - `insert(word)`: Insert a word into the Trie - O(m) where m is word length
  - `searchPrefix(prefix)`: Find all words starting with prefix - O(m + n)
  - `contains(word)`: Check if a word exists - O(m)

### 3. **AutocompleteService.java**
- Main service class that provides autocomplete functionality
- **Features:**
  - Uses Trie for efficient prefix matching
  - Maintains word frequency for ranking suggestions
  - Sorts results by frequency (most searched first), then alphabetically
  - Limits results to top N suggestions

### 4. **AutocompleteDemo.java**
- Demonstration of the autocomplete system with example usage

## Design Decisions

### Why Trie?
- **Efficient Prefix Matching**: O(m) time to find all words with a given prefix
- **Space Efficient**: Shared prefixes are stored only once
- **Fast Lookups**: Ideal for autocomplete where users type character by character

### Why Frequency-Based Ranking?
- **User Experience**: Most frequently searched terms appear first
- **Relevance**: Popular searches are likely what users want
- **Adaptive**: System learns from user behavior

## Time & Space Complexity

### Time Complexity:
- **Insert**: O(m) - where m is the length of the word
- **Search**: O(m + n) - where m is prefix length, n is number of matches
- **Get Suggestions**: O(m + n log n) - search + sorting

### Space Complexity:
- **Trie**: O(ALPHABET_SIZE * N * M) - where N is number of words, M is average length
- **Frequency Map**: O(N) - one entry per unique word

## How to Run

```bash
# Compile all Java files
javac *.java

# Run the demo
java AutocompleteDemo
```

## Example Output

```
=== Autocomplete Suggestions ===

Search for 'app':
  - apple
  - application
  - app
  - apply

Search for 'ca':
  - car
  - card
  - care
  - careful
  - cat

Search for 'ele':
  - elephant
  - eleven
  - elevator
```

## Future Enhancements

1. **Persistence**: Store dictionary and frequencies in database
2. **Caching**: Cache popular prefix searches
3. **Fuzzy Matching**: Handle typos and similar words
4. **Context-Aware**: Consider user history and preferences
5. **Multi-threading**: Handle concurrent requests
6. **Distributed System**: Scale across multiple servers

