package ai.prahari.pii;

/**
 * Checksum algorithms used to cut false positives. A random 12-digit order number passes
 * the Aadhaar format check but fails Verhoeff nine times out of ten.
 */
public final class Checksums {

    private Checksums() {
    }

    // Verhoeff tables: multiplication in the dihedral group D5, a permutation, and the inverse.
    private static final int[][] D = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
            {1, 2, 3, 4, 0, 6, 7, 8, 9, 5},
            {2, 3, 4, 0, 1, 7, 8, 9, 5, 6},
            {3, 4, 0, 1, 2, 8, 9, 5, 6, 7},
            {4, 0, 1, 2, 3, 9, 5, 6, 7, 8},
            {5, 9, 8, 7, 6, 0, 4, 3, 2, 1},
            {6, 5, 9, 8, 7, 1, 0, 4, 3, 2},
            {7, 6, 5, 9, 8, 2, 1, 0, 4, 3},
            {8, 7, 6, 5, 9, 3, 2, 1, 0, 4},
            {9, 8, 7, 6, 5, 4, 3, 2, 1, 0}};

    private static final int[][] P = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
            {1, 5, 7, 6, 2, 8, 3, 0, 9, 4},
            {5, 8, 0, 3, 7, 9, 6, 1, 4, 2},
            {8, 9, 1, 6, 0, 4, 3, 5, 2, 7},
            {9, 4, 5, 3, 1, 2, 6, 8, 7, 0},
            {4, 2, 8, 6, 5, 7, 3, 9, 0, 1},
            {2, 7, 9, 3, 8, 0, 6, 4, 1, 5},
            {7, 0, 4, 6, 9, 1, 3, 2, 5, 8}};

    private static final int[] INV = {0, 4, 3, 2, 1, 5, 6, 7, 8, 9};

    /** True when the digit string (check digit last) passes the Verhoeff checksum. */
    public static boolean verhoeffValid(String digits) {
        int c = 0;
        int len = digits.length();
        for (int i = 0; i < len; i++) {
            int digit = digits.charAt(len - 1 - i) - '0';
            if (digit < 0 || digit > 9) {
                return false;
            }
            c = D[c][P[i % 8][digit]];
        }
        return c == 0;
    }

    /** Computes the Verhoeff check digit for a payload (used to build valid test data). */
    public static int verhoeffCheckDigit(String payload) {
        int c = 0;
        int len = payload.length();
        for (int i = 0; i < len; i++) {
            int digit = payload.charAt(len - 1 - i) - '0';
            c = D[c][P[(i + 1) % 8][digit]];
        }
        return INV[c];
    }

    /** True when the digit string passes the Luhn (mod 10) checksum used by payment cards. */
    public static boolean luhnValid(String digits) {
        int sum = 0;
        boolean doubleIt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (d < 0 || d > 9) {
                return false;
            }
            if (doubleIt) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            doubleIt = !doubleIt;
        }
        return sum % 10 == 0;
    }
}
