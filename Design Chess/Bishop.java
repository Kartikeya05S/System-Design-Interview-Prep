public class Bishop extends Piece {
    public Bishop(Color color) {
        super(color);
    }

    @Override
    public boolean canMove(Board board, Position from, Position to) {
        // Diagonal (equal row/col change) with nothing in between.
        boolean diagonal = Math.abs(to.row - from.row) == Math.abs(to.col - from.col);
        return diagonal && board.isPathClear(from, to);
    }

    @Override
    public char symbol() {
        return 'B';
    }
}
