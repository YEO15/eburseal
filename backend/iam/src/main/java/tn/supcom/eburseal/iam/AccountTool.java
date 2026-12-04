package tn.supcom.eburseal.iam;

import java.io.Console;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Administration tool: prints one account line
 * ({@code login:ROLE:institution:$argon2id$...}) for a password typed without echo.
 * Task 14: the lines are then imported into PostgreSQL with deploy/db/import-accounts.sh.
 *
 * <p>The stored value is Argon2id(SHA3-224(password)), matching what the client sends.
 * Usage: {@code java ... tn.supcom.eburseal.iam.AccountTool [--password-stdin] <login> <ROLE> [institution] [--append <file>]}
 * or {@code ... AccountTool --client-hash} to print SHA3-224(password) for API tests.
 * Use {@code --append} rather than a shell redirection: a redirected output hides the
 * console, and the password could not be read without echo.
 * For automation (CI), {@code --password-stdin} reads the password from the standard input
 * instead of the console (never from the command line, which other users can see).
 */
public final class AccountTool {

    private AccountTool() {
    }

    public static void main(String[] args) throws Exception {
        boolean fromStdin = false;
        if (args.length > 0 && args[0].equals("--password-stdin")) {
            fromStdin = true;
            args = Arrays.copyOfRange(args, 1, args.length);
        }
        String appendTo = null;
        int n = args.length;
        if (n >= 2 && args[n - 2].equals("--append")) {
            appendTo = args[n - 1];
            args = java.util.Arrays.copyOf(args, n - 2);
        }
        Console console = System.console();
        if (console == null && !fromStdin) {
            System.err.println("Run this tool in a terminal (the password is read without echo).");
            System.exit(2);
        }
        boolean clientHashOnly = args.length == 1 && args[0].equals("--client-hash");
        if (!clientHashOnly && (args.length < 2 || args.length > 3)) {
            System.err.println("Usage: AccountTool [--password-stdin] <login> <ROLE> [institution] [--append <file>] | --client-hash");
            System.exit(2);
        }
        char[] password = fromStdin ? readLine() : console.readPassword("Password: ");
        if (password == null || password.length == 0) {
            System.err.println("Empty password.");
            System.exit(1);
        }
        if (!clientHashOnly && !fromStdin) {
            char[] confirm = console.readPassword("Again: ");
            if (!Arrays.equals(password, confirm)) {
                System.err.println("Passwords differ.");
                System.exit(1);
            }
            Arrays.fill(confirm, '\0');
        }
        String clientHash = clientHash(password);
        Arrays.fill(password, '\0');
        if (clientHashOnly) {
            System.out.println(clientHash);
            return;
        }
        String institution = args.length == 3 ? args[2] : "";
        String stored = new PasswordHasher().hash(clientHash.getBytes(StandardCharsets.US_ASCII));
        String line = args[0] + ":" + args[1] + ":" + institution + ":" + stored;
        if (appendTo == null) {
            System.out.println(line);
        } else {
            java.nio.file.Files.writeString(java.nio.file.Path.of(appendTo), line + System.lineSeparator(),
                    StandardCharsets.US_ASCII, java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
            System.out.println("Account " + args[0] + " appended to " + appendTo);
        }
    }

    private static char[] readLine() throws java.io.IOException {
        java.io.BufferedReader in = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line = in.readLine();
        return line == null ? null : line.toCharArray();
    }

    /** SHA3-224 of the UTF-8 password, lowercase hex: what the client sends as "password". */
    public static String clientHash(char[] password) throws NoSuchAlgorithmException {
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        byte[] utf8 = new byte[encoded.remaining()];
        encoded.get(utf8);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA3-224").digest(utf8));
        } finally {
            Arrays.fill(utf8, (byte) 0);
            Arrays.fill(encoded.array(), (byte) 0);
        }
    }
}
