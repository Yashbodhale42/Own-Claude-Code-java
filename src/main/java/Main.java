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

        // Build the Read tool
        String parametersJson =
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

        var parametersNode = mapper.readTree(parametersJson);

        FunctionDefinition readFunction =
                FunctionDefinition.builder()
                        .name("Read")
                        .description("Read and return the contents of a file")
                        .parameters(JsonValue.from(parametersNode))
                        .build();

        var readTool = ChatCompletionTool.builder().function(readFunction).build();

        OpenAIClient client = OpenAIOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).build();

        // Step 1: Initialize messages list with the user prompt
        List<ChatCompletionMessageParam> messages = new ArrayList<>();
        messages.add(
                ChatCompletionMessageParam.ofUser(
                        ChatCompletionUserMessageParam.builder().content(prompt).build()));

        // Step 2: Agent loop
        while (true) {
            System.err.println("Sending request to AI...");

            ChatCompletion response =
                    client.chat()
                            .completions()
                            .create(
                                    ChatCompletionCreateParams.builder()
                                            .model("anthropic/claude-haiku-4.5")
                                            .messages(messages)
                                            .tools(List.of(readTool))
                                            .build());

            if (response.choices().isEmpty()) {
                throw new RuntimeException("no choices in response");
            }

            var choice = response.choices().get(0);
            var message = choice.message();

            // Step 3: Add assistant's response to messages
            messages.add(
                    ChatCompletionMessageParam.ofAssistant(
                            ChatCompletionAssistantMessageParam.builder()
                                    .content(message.content().orElse(""))
                                    .toolCalls(message.toolCalls().orElse(List.of()))
                                    .build()));

            // Step 5: If no tool calls, print final answer and exit
            var toolCalls = message.toolCalls();
            if (toolCalls.isEmpty() || toolCalls.get().isEmpty()) {
                System.out.print(message.content().orElse(""));
                break;
            }

            // Step 4: Execute each tool call
            for (var toolCall : toolCalls.get()) {
                String functionName = toolCall.function().name();
                System.err.println("Tool called: " + functionName);

                String argumentsJson = toolCall.function().arguments();
                var argumentsNode = mapper.readTree(argumentsJson);
                String filePath = argumentsNode.get("file_path").asText();
                System.err.println("Reading file: " + filePath);

                // Execute the Read tool
                String fileContents = Files.readString(Paths.get(filePath));

                // Add tool result to messages (NOT to stdout)
                messages.add(
                        ChatCompletionMessageParam.ofTool(
                                ChatCompletionToolMessageParam.builder()
                                        .toolCallId(toolCall.id())
                                        .content(fileContents)
                                        .build()));
            }
        }
    }
}