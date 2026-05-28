/**
 * Base class for every piece. The key design choice: each piece type knows its
 * own movement rule via canMove(). The board and game logic never switch on
 * piece type — they just ask the piece. Adding a new variant piece = one class.
 *
 * canMove() validates the piece's geometry (and path, for sliding pieces).
 * It does NOT check whether the destination holds a friendly piece — that's a
 * board-level rule the game enforces once for all pieces (DRY).
 */
public abstract class Piece {
    protected final Color color;

    protected Piece(Color color) {
        this.color = color;
    }

    public Color getColor() {
        return color;
    }

    public abstract boolean canMove(Board board, Position from, Position to);

    /** Uppercase letter identifying the piece type; the board cases it by color. */
    public abstract char symbol();
}
