public class ChessDemo {
    public static void main(String[] args) {
        ChessGame game = new ChessGame();
        System.out.println("Starting position:");
        game.getBoard().print();

        System.out.println("\n-- moves --");
        game.move(pos("e2"), pos("e4"));   // white pawn, double step
        game.move(pos("d7"), pos("d5"));   // black pawn, double step
        game.move(pos("e4"), pos("d5"));   // white pawn captures diagonally

        // Illegal: black bishop c8 is boxed in by its own pawns (blocked path).
        game.move(pos("c8"), pos("a6"));

        game.move(pos("b8"), pos("c6"));   // black knight, L-shape
        game.move(pos("d1"), pos("h5"));   // white queen slides diagonally

        // Illegal: not your turn (white tries to move again).
        game.move(pos("a2"), pos("a3"));

        System.out.println("\nBoard after the sequence:");
        game.getBoard().print();
    }

    /** Convert chess notation like "e2" into a Position(row, col). */
    private static Position pos(String square) {
        int col = square.charAt(0) - 'a';
        int row = 8 - (square.charAt(1) - '0');
        return new Position(row, col);
    }
}
