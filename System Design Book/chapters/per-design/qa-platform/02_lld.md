# Part II — Low-Level Design

The LLD is the single-process Q&A system the repo implements. The
key abstractions are the Post hierarchy (Question, Answer,
Comment), votes, tags, and reputation as an Observer of vote
events.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Users, questions, answers, comments,
   votes, tags, reputation, search.
2. **Nouns.** `User`, `Post`, `Question`, `Answer`, `Comment`,
   `Vote`, `VoteType`, `Tag`, `ReputationManager`,
   `SearchStrategy`, `StackOverflowService`.
3. **Behaviors.** `postQuestion`, `postAnswer`, `addComment`,
   `vote`, `acceptAnswer`, `searchQuestions`.
4. **Pattern.** **Observer** for reputation (listens to vote
   events); **Strategy** for search (keyword / tag / user).
5. **API.** Above + queries.
6. **Hard part.** **Vote uniqueness** (one vote per user per post)
   + **derived reputation** (always recomputable from vote log).

## Chapter 6 — The class diagram

```text
                ┌──────────────────────────┐
                │ StackOverflowService     │
                │  users:     Map           │
                │  questions: Map           │
                │  answers:   Map           │
                │  reputationManager        │
                │  ─────────                │
                │  createUser, postQuestion │
                │  postAnswer, addComment   │
                │  vote, acceptAnswer       │
                │  searchQuestions          │
                └────────────┬─────────────┘
                              │
            ┌─────────────────┼─────────────────┐
            ▼                 ▼                 ▼
       ┌────────┐      ┌──────────┐      ┌────────────────┐
       │ User   │      │ Post     │ ←─── │ PostObserver    │
       │ id, name│      │ id       │      │  onPostEvent()  │
       │ rep    │      │ author   │      └─────────┬───────┘
       └────────┘      │ score    │                │
                       │ votes    │     ┌──────────┴────────┐
                       └────┬─────┘     │ ReputationManager  │
                            │           │  on vote → user.rep │
                  ┌─────────┼──────┐    └────────────────────┘
                  ▼         ▼      ▼
            ┌────────┐ ┌──────┐ ┌──────┐
            │Question│ │Answer│ │Comment│
            │ tags   │ │ accepted │     │
            └────────┘ └──────┘ └──────┘

   SearchStrategy: KeywordSearch | TagSearch | UserSearch
```

**Reading the diagram.** Post hierarchy with `Post` as abstract
base; `Question`, `Answer`, `Comment` extend it. **PostObserver**
fires on votes / accepts / new posts; `ReputationManager` listens
and updates user reputation. Search is a list of pluggable
strategies applied in sequence.

## Chapter 7 — Code walkthrough

### 7.1 The `Post` hierarchy

```java
public abstract class Post {
    protected final String id;
    protected final User author;
    protected final String body;
    protected final long createdAt;
    protected final List<PostObserver> observers = new ArrayList<>();
    protected final Map<String, VoteType> votes = new HashMap<>();
    protected final List<Comment> comments = new ArrayList<>();

    public int getScore() {
        return (int) votes.values().stream()
            .mapToInt(v -> v == VoteType.UP ? 1 : -1)
            .sum();
    }

    public synchronized void vote(User voter, VoteType type) {
        votes.put(voter.getId(), type);   // overwrites any prior vote
        for (PostObserver o : observers) {
            o.onVote(this, voter, type);
        }
    }
}

public class Question extends Post {
    private final String title;
    private final Set<Tag> tags;
    private Answer acceptedAnswer;
    private final List<Answer> answers = new ArrayList<>();

    public synchronized void acceptAnswer(User acceptor, Answer a) {
        if (!acceptor.equals(this.author))
            throw new IllegalStateException("Only author can accept");
        if (acceptedAnswer != null)
            throw new IllegalStateException("Already has accepted answer");
        this.acceptedAnswer = a;
        for (PostObserver o : observers) o.onAccept(this, a);
    }
}
```

**Three things to call out:**
1. **Vote uniqueness** is enforced by `Map<userId, VoteType>` — a
   user's second vote overwrites the first.
2. **`synchronized vote`** ensures concurrent votes don't corrupt
   the map or fire observers in a weird order.
3. **Observer-driven side effects** — the post itself doesn't know
   about reputation. The `ReputationManager` listens.

### 7.2 The `ReputationManager` (Observer)

```java
public class ReputationManager implements PostObserver {
    private static final int UPVOTE_REP = 10;
    private static final int DOWNVOTE_REP = -2;
    private static final int ACCEPT_REP = 15;

    @Override
    public void onVote(Post post, User voter, VoteType type) {
        int delta = type == VoteType.UP ? UPVOTE_REP : DOWNVOTE_REP;
        post.getAuthor().changeReputation(delta);
    }

    @Override
    public void onAccept(Question q, Answer a) {
        a.getAuthor().changeReputation(ACCEPT_REP);
    }
}
```

The `ReputationManager` is the **only one** that updates
reputation. Everything else just emits events.

This is also why reputation is **trivially replayable**: process
the vote/accept event log from genesis, and the same user reputation
emerges.

### 7.3 Search strategies

```java
public interface SearchStrategy {
    List<Question> filter(List<Question> candidates);
}

public class KeywordSearchStrategy implements SearchStrategy {
    private final String keyword;
    public List<Question> filter(List<Question> candidates) {
        return candidates.stream()
            .filter(q -> q.getTitle().contains(keyword)
                       || q.getBody().contains(keyword))
            .toList();
    }
}

public class TagSearchStrategy implements SearchStrategy {
    private final Tag tag;
    public List<Question> filter(List<Question> candidates) {
        return candidates.stream()
            .filter(q -> q.getTags().contains(tag))
            .toList();
    }
}
```

`StackOverflowService.searchQuestions(strategies)` applies them in
sequence — each filters the result of the previous. Composable
search.

In HLD, this is replaced by Elasticsearch, but the **interface
contract is the same**.

### 7.4 The service

```java
public class StackOverflowService {
    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Question> questions = new HashMap<>();
    private final Map<String, Answer> answers = new HashMap<>();
    private final ReputationManager reputationManager = new ReputationManager();

    public Question postQuestion(User author, String title, String body, Set<Tag> tags) {
        Question q = new Question(genId(), title, body, author, tags);
        q.addObserver(reputationManager);
        questions.put(q.getId(), q);
        return q;
    }

    public void vote(User voter, Post post, VoteType type) {
        post.vote(voter, type);   // fires observer
    }
}
```

The service wires observers and stores posts. **Voting and
posting are the same simple pattern: mutate + observer fire**.

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Two votes from same user | `Map<userId, VoteType>` — last write wins | UNIQUE constraint on (user, post) in DB |
| Concurrent observer notifications | Synchronized vote method | Event ordering via Kafka partition key |
| Reputation update from concurrent votes | Single ReputationManager instance; atomic add | Kafka consumer with idempotent dedup |
| Accept twice | Guard in `acceptAnswer` | Versioned row in DB |

The key invariants:
- **One user, one vote per post** — enforced by map (LLD) or
  unique constraint (HLD).
- **Reputation is derived** — recomputable from event log.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Observer for reputation | Decoupled, replayable | One more class |
| `Map<userId, VoteType>` for vote uniqueness | Simple, atomic with map ops | In-memory only; HLD persists |
| Strategy for search | Composable filters | One interface per strategy |
| `synchronized vote` | Correct under contention | Slight throughput limit per post |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **Post hierarchy** (Post → Question/Answer/Comment).
2. **Vote map** ensures one-per-user.
3. **Observer for reputation** — decoupled, replayable.
4. **Strategy for search** — composable filters.
5. **Hard part**: vote uniqueness + derived reputation. Map +
   Observer solve it.

The LLD survives to HLD. The vote map becomes a SQL UNIQUE
constraint; the Observer becomes a Kafka consumer; search
strategies become Elasticsearch queries.
