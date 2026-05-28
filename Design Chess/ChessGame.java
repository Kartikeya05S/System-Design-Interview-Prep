/**
 * Drives the game: whose turn it is, validating moves, applying captures.
 *
 * Move validation is layered:
 *   1. board-level rules the same for everyone (in bounds, your piece, not
 *      capturing your own piece),
 *   2. the piece's own geometry rule (piece.canMove).
 *
 * Win condition is simplified to "capture the opponent's king" so the design
 * stays focused — full check/checkmate is noted as an extension.
 */
public class ChessGame {
    private final Board board = new Board();
    private final Player white = new Player("White", Color.WHITE);
    private final Player black = new Player("Black", Color.BLACK);
    private Color turn = Color.WHITE;
    private boolean over = false;

    public Board getBoard() {
        return board;
    }

    public boolean isOver() {
        return over;
    }

    public Player currentPlayer() {
        return turn == Color.WHITE ? white : black;
    }

    /** Attempt a move. Returns true and applies it if legal; otherwise prints why. */
    public boolean move(Position from, Position to) {
        if (over) {
            System.out.println("Game is over.");
            return false;
        }
        if (!from.isInBounds() || !to.isInBounds()) {
            return reject("off the board");
        }

        Piece piece = board.getPiece(from);
        if (piece == null) {
            return reject("no piece at " + from);
        }
        if (piece.getColor() != turn) {
            return reject("it's " + turn + "'s turn");
        }

        Piece target = board.getPiece(to);
        if (target != null && target.getColor() == turn) {
            return reject("cannot capture your own piece");
        }
        if (!piece.canMove(board, from, to)) {
            return reject(piece.getClass().getSimpleName() + " cannot move " + from + "->" + to);
        }

        // Legal. Capturing the king ends the game.
        if (target instanceof King) {
            applyMove(piece, from, to);
            over = true;
            System.out.println(turn + " captures the king — " + turn + " wins!");
            return true;
        }

        applyMove(piece, from, to);
        System.out.println(turn + " moves " + piece.getClass().getSimpleName() + " " + from + "->" + to
                + (target != null ? " (captures " + target.getClass().getSimpleName() + ")" : ""));
        turn = (turn == Color.WHITE) ? Color.BLACK : Color.WHITE;
        return true;
    }

    private void applyMove(Piece piece, Position from, Position to) {
        board.setPiece(to, piece);
        board.setPiece(from, null);
    }

    private boolean reject(String reason) {
        System.out.println("Illegal move (" + turn + "): " + reason);
        return false;
    }
}
