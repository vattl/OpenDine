import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Loads the selected SDK. Never opens a network connection. */
public final class MerchantFrameworkProbe {
    public static void main(String[] argv) throws Exception {
        if (argv.length != 2) throw new IllegalArgumentException("framework and corpus required");
        boolean langchain = "langchain4j".equals(argv[0]);
        if (!langchain && !"spring-ai".equals(argv[0])) throw new IllegalArgumentException("Unsupported framework");
        Class<?> type = Class.forName(langchain ? "dev.langchain4j.data.message.UserMessage" : "org.springframework.ai.chat.prompt.Prompt");
        int count = 0;
        for (String line : Files.readAllLines(Paths.get(argv[1]), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.trim().isEmpty()) continue;
            String[] sample = line.split("\\t", -1);
            if (sample.length != 3) throw new IllegalArgumentException("Malformed corpus line");
            String input = sample[1];
            String recovered;
            if (langchain) {
                Object userMessage = type.getMethod("from", String.class).invoke(null, input);
                recovered = (String) type.getMethod("singleText").invoke(userMessage);
            } else {
                Object prompt = type.getConstructor(String.class).newInstance(input);
                List<?> messages = (List<?>) type.getMethod("getInstructions").invoke(prompt);
                if (messages.size() != 1) throw new AssertionError("Unexpected message count");
                Object message = messages.get(0);
                recovered = (String) message.getClass().getMethod("getText").invoke(message);
            }
            if (!input.equals(recovered)) throw new AssertionError("Round-trip mismatch: " + sample[0]);
            count++;
        }
        System.out.println(argv[0] + " SDK message round-trips: " + count);
    }
}
