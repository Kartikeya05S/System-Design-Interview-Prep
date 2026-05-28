public class Queen extends Piece {
    public Queen(Color color) {
        super(color);
    }

    @Override
    public boolean canMove(Board board, Position from, Position to) {
        // Rook move OR bishop move.
        boolean straight = (from.row == to.row) || (from.col == to.col);
        boolean diagonal = Math.abs(to.row - from.row) == Math.abs(to.col - from.col);
        return (straight || diagonal) && board.isPathClear(from, to);
    }

    @Override
    public char symbol() {
        return 'Q';
    }
}
