public class Rook extends Piece {
    public Rook(Color color) {
        super(color);
    }

    @Override
    public boolean canMove(Board board, Position from, Position to) {
        // Straight line (same row or same column) with nothing in between.
        boolean straight = (from.row == to.row) || (from.col == to.col);
        return straight && board.isPathClear(from, to);
    }

    @Override
    public char symbol() {
        return 'R';
    }
}
