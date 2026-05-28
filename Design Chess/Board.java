/**
 * 8x8 grid of pieces (null = empty). Owns board-level geometry helpers that are
 * shared by all pieces, so movement rules stay DRY.
 */
public class Board {
    private final Piece[][] grid = new Piece[8][8];

    public Board() {
        setupStandard();
    }

    public Piece getPiece(Position p) {
        return grid[p.row][p.col];
    }

    public void setPiece(Position p, Piece piece) {
        grid[p.row][p.col] = piece;
    }

    public boolean isEmpty(Position p) {
        return grid[p.row][p.col] == null;
    }

    /**
     * True if every square strictly between `from` and `to` is empty, walking in
     * straight or diagonal steps. Used by Rook/Bishop/Queen (sliding pieces).
     */
    public boolean isPathClear(Position from, Position to) {
        int dr = Integer.signum(to.row - from.row);
        int dc = Integer.signum(to.col - from.col);
        int r = from.row + dr;
        int c = from.col + dc;
        while (r != to.row || c != to.col) {
            if (grid[r][c] != null) {
                return false;
            }
            r += dr;
            c += dc;
        }
        return true;
    }

    private void setupStandard() {
        // Black on rows 0-1 (top), White on rows 6-7 (bottom).
        placeBackRank(0, Color.BLACK);
        placeBackRank(7, Color.WHITE);
        for (int col = 0; col < 8; col++) {
            grid[1][col] = new Pawn(Color.BLACK);
            grid[6][col] = new Pawn(Color.WHITE);
        }
    }

    private void placeBackRank(int row, Color color) {
        grid[row][0] = new Rook(color);
        grid[row][1] = new Knight(color);
        grid[row][2] = new Bishop(color);
        grid[row][3] = new Queen(color);
        grid[row][4] = new King(color);
        grid[row][5] = new Bishop(color);
        grid[row][6] = new Knight(color);
        grid[row][7] = new Rook(color);
    }

    /** Print the board; white pieces uppercase, black lowercase, '.' empty. */
    public void print() {
        for (int r = 0; r < 8; r++) {
            StringBuilder sb = new StringBuilder((8 - r) + " ");
            for (int c = 0; c < 8; c++) {
                Piece p = grid[r][c];
                if (p == null) {
                    sb.append(". ");
                } else {
                    char s = p.symbol();
                    sb.append(p.getColor() == Color.WHITE ? s : Character.toLowerCase(s)).append(' ');
                }
            }
            System.out.println(sb.toString());
        }
        System.out.println("  a b c d e f g h");
    }
}
