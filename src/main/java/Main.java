import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Main {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) {
        if (args.length < 2 || !"-p".equals(args[0])) {
            System.err.println("Usage: program -p <prompt>");
            System.exit(1);
        }

        String prompt = args[1];

        String apiKey = System.getenv("OPENROUTER_API_KEY");
        String baseUrl = System.getenv("OPENROUTER_BASE_URL");
        if (baseUrl == null || baseUrl.isEmpty()) {
            baseUrl = "https://openrouter.ai/api/v1";
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new RuntimeException("OPENROUTER_API_KEY is not set");
        }

        try {
            HttpClient client =
                    HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", "anthropic/claude-haiku-4.5");
            payload.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            payload.put(
                    "tools",
                    List.of(
                            Map.of(
                                    "type",
                                    "function",
                                    "function",
                                    Map.of(
                                            "name", "Read",
                                            "description", "Read and return the contents of a file",
                                            "parameters",
                                                    Map.of(
                                                            "type", "object",
                                                            "properties",
                                                                    Map.of(
                                                                            "file_path",
                                                                            Map.of(
                                                                                    "type",
                                                                                            "string",
                                                                                    "description",
                                                                                            "The path"
                                                                                                + " to the"
                                                                                                + " file"
                                                                                                + " to read")),
                                                            "required", List.of("file_path"))))));

            HttpRequest request =
                    HttpRequest.newBuilder()
                            .uri(URI.create(baseUrl + "/chat/completions"))
                            .header("Authorization", "Bearer " + apiKey)
                            .header("Content-Type", "application/json")
                            .header("HTTP-Referer", "https://codecrafters.io")
                            .header("X-Title", "codecrafters-claude-code-java")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            MAPPER.writeValueAsString(payload),
                                            StandardCharsets.UTF_8))
                            .build();

            HttpResponse<String> response =
                    client.send(
                            request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw new RuntimeException(
                        "OpenRouter request failed: "
                                + response.statusCode()
                                + " "
                                + response.body());
            }

            JsonNode body = MAPPER.readTree(response.body());
            JsonNode choices = body.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new RuntimeException("no choices in response");
            }

            JsonNode message = choices.get(0).path("message");
            JsonNode toolCalls = message.path("tool_calls");
            if (toolCalls.isArray() && !toolCalls.isEmpty()) {
                JsonNode firstToolCall = toolCalls.get(0);
                JsonNode function = firstToolCall.path("function");
                if ("Read".equals(function.path("name").asText(""))) {
                    JsonNode toolArgs = MAPPER.readTree(function.path("arguments").asText("{}"));
                    String filePath = toolArgs.path("file_path").asText("");
                    System.out.print(Files.readString(Path.of(filePath), StandardCharsets.UTF_8));
                    return;
                }
            }

            System.out.print(message.path("content").asText(""));
        } catch (IOException e) {
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}