public class King extends Piece {
    public King(Color color) {
        super(color);
    }

    @Override
    public boolean canMove(Board board, Position from, Position to) {
        int dr = Math.abs(to.row - from.row);
        int dc = Math.abs(to.col - from.col);
        // One square in any direction.
        return dr <= 1 && dc <= 1 && (dr + dc > 0);
    }

    @Override
    public char symbol() {
        return 'K';
    }
}
