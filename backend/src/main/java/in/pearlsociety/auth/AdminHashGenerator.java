package in.pearlsociety.auth;

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import java.io.Console;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/**
 * Operator CLI utility to generate Argon2id password hashes for society admin provisioning.
 * Never logs or commits plaintext passwords; reads from interactive console or stdin and prints
 * only the Argon2id PHC hash to stdout.
 */
public final class AdminHashGenerator {
    private AdminHashGenerator() {}

    public static void main(String[] args) {
        String rawPassword;
        Console console = System.console();
        if (console != null) {
            char[] chars = console.readPassword("Enter temporary/initial admin password (min 12 chars): ");
            rawPassword = chars == null ? "" : new String(chars);
        } else {
            try (Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {
                rawPassword = scanner.hasNextLine() ? scanner.nextLine() : "";
            }
        }
        if (rawPassword.length() < 12) {
            System.err.println("Error: password must be at least 12 characters.");
            System.exit(1);
        }
        Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        System.out.println(encoder.encode(rawPassword));
    }
}
