public class Pawn extends Piece {
    public Pawn(Color color) {
        super(color);
    }

    @Override
    public boolean canMove(Board board, Position from, Position to) {
        // White starts at the bottom (row 6) and moves up (row decreases);
        // black starts at the top (row 1) and moves down (row increases).
        int forward = (color == Color.WHITE) ? -1 : 1;
        int startRow = (color == Color.WHITE) ? 6 : 1;
        int dr = to.row - from.row;
        int dc = to.col - from.col;

        // Straight move onto an empty square: one step, or two from the start row.
        if (dc == 0) {
            if (dr == forward && board.isEmpty(to)) {
                return true;
            }
            boolean twoStep = dr == 2 * forward && from.row == startRow
                    && board.isEmpty(to)
                    && board.isEmpty(new Position(from.row + forward, from.col));
            return twoStep;
        }

        // Diagonal step: only legal when capturing an enemy piece.
        if (Math.abs(dc) == 1 && dr == forward) {
            Piece target = board.getPiece(to);
            return target != null && target.getColor() != color;
        }
        return false;
    }

    @Override
    public char symbol() {
        return 'P';
    }
}
