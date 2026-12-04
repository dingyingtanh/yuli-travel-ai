package cn.huke.xingji.aicodehelper.ai.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
@ConfigurationProperties(prefix = "langchain4j.open-ai.chat-model")
@Data
public class DeepSeekChatModel {
    private String baseUrl;

    private String modelName;

    @ToString.Exclude
    private String apiKey;

    @Resource
    private ChatModelListener chatModelListener;

    @Bean("chatModel")
    @Primary
    public ChatModel myDsChatModel(){
       return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .logRequests(false)
                .logResponses(false)
                .listeners(chatModelListener)
                .build();
    }

    @Bean("streamingChatModel")
    @Primary
    public StreamingChatModel myDsStreamingChatModel(){
       return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .logRequests(false)
                .logResponses(false)
                .listeners(chatModelListener)
                .build();
    }
}
