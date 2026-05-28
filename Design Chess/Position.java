/** A square on the board. row and col are 0..7 (row 0 = top). */
public class Position {
    public final int row;
    public final int col;

    public Position(int row, int col) {
        this.row = row;
        this.col = col;
    }

    public boolean isInBounds() {
        return row >= 0 && row < 8 && col >= 0 && col < 8;
    }

    @Override
    public String toString() {
        // Show in chess notation, e.g. (6,4) -> "e2".
        char file = (char) ('a' + col);
        int rank = 8 - row;
        return "" + file + rank;
    }
}
