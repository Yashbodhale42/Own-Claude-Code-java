import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessageParam;
import com.openai.models.chat.completions.ChatCompletionTool;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import com.openai.models.chat.completions.ChatCompletionUserMessageParam;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public class Main {
    public static void main(String[] args) throws Exception {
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

        ObjectMapper mapper = new ObjectMapper();

        // ── Read tool ──────────────────────────────────────────
        String readParametersJson =
                """
                {
                    "type": "object",
                    "properties": {
                        "file_path": {
                            "type": "string",
                            "description": "The path to the file to read"
                        }
                    },
                    "required": ["file_path"]
                }
                """;

        FunctionDefinition readFunction =
                FunctionDefinition.builder()
                        .name("Read")
                        .description("Read and return the contents of a file")
                        .parameters(JsonValue.from(mapper.readTree(readParametersJson)))
                        .build();

        var readTool = ChatCompletionTool.builder().function(readFunction).build();

        // ── Write tool ─────────────────────────────────────────
        String writeParametersJson =
                """
                {
                    "type": "object",
                    "properties": {
                        "file_path": {
                            "type": "string",
                            "description": "The path of the file to write to"
                        },
                        "content": {
                            "type": "string",
                            "description": "The content to write to the file"
                        }
                    },
                    "required": ["file_path", "content"]
                }
                """;

        FunctionDefinition writeFunction =
                FunctionDefinition.builder()
                        .name("Write")
                        .description("Write content to a file")
                        .parameters(JsonValue.from(mapper.readTree(writeParametersJson)))
                        .build();

        var writeTool = ChatCompletionTool.builder().function(writeFunction).build();

        // ── Client ─────────────────────────────────────────────
        OpenAIClient client = OpenAIOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).build();

        // ── Initialize messages ────────────────────────────────
        List<ChatCompletionMessageParam> messages = new ArrayList<>();
        messages.add(
                ChatCompletionMessageParam.ofUser(
                        ChatCompletionUserMessageParam.builder().content(prompt).build()));

        // ── Agent loop ─────────────────────────────────────────
        while (true) {
            System.err.println("Sending request to AI...");

            ChatCompletion response =
                    client.chat()
                            .completions()
                            .create(
                                    ChatCompletionCreateParams.builder()
                                            .model("anthropic/claude-haiku-4.5")
                                            .messages(messages)
                                            .tools(
                                                    List.of(
                                                            readTool,
                                                            writeTool)) // both tools advertised
                                            .build());

            if (response.choices().isEmpty()) {
                throw new RuntimeException("no choices in response");
            }

            var choice = response.choices().get(0);
            var message = choice.message();

            // Add assistant response to history
            messages.add(
                    ChatCompletionMessageParam.ofAssistant(
                            ChatCompletionAssistantMessageParam.builder()
                                    .content(message.content().orElse(""))
                                    .toolCalls(message.toolCalls().orElse(List.of()))
                                    .build()));

            // No tool calls = final answer
            var toolCalls = message.toolCalls();
            if (toolCalls.isEmpty() || toolCalls.get().isEmpty()) {
                System.out.print(message.content().orElse(""));
                break;
            }

            // Execute each tool call
            for (var toolCall : toolCalls.get()) {
                String functionName = toolCall.function().name();
                System.err.println("Tool called: " + functionName);

                var argumentsNode = mapper.readTree(toolCall.function().arguments());
                String toolResult;

                if ("Read".equals(functionName)) {
                    String filePath = argumentsNode.get("file_path").asText();
                    System.err.println("Reading file: " + filePath);
                    toolResult = Files.readString(Paths.get(filePath));

                } else if ("Write".equals(functionName)) {
                    String filePath = argumentsNode.get("file_path").asText();
                    String content = argumentsNode.get("content").asText();
                    System.err.println("Writing file: " + filePath);
                    Files.writeString(Paths.get(filePath), content);
                    toolResult = "File written successfully";

                } else {
                    toolResult = "Unknown tool: " + functionName;
                }

                // Send tool result back to AI
                messages.add(
                        ChatCompletionMessageParam.ofTool(
                                ChatCompletionToolMessageParam.builder()
                                        .toolCallId(toolCall.id())
                                        .content(toolResult)
                                        .build()));
            }
        }
    }
}
