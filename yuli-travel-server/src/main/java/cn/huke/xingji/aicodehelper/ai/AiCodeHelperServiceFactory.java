package cn.huke.xingji.aicodehelper.ai;

import cn.huke.xingji.aicodehelper.chat.ConversationStore;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.AiServices;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Flux;

@Configuration
public class AiCodeHelperServiceFactory {

    @Resource
    private ChatModel chatModel;

    @Resource
    private ContentRetriever contentRetriever;

    @Resource
    private McpToolProvider mcpToolProvider;

    @Resource
    private StreamingChatModel streamingChatModel;

    @Resource
    private ConversationStore conversations;
//    @Bean
//    public AiCodeHelperService aiCodeHelperService() {
//        return AiServices.create(AiCodeHelperService.class, chatModel);
//    }

    /**
     * 会话记忆
     * @return
     */
    @Bean("aiCodeHelperService")
    public AiCodeHelperService aiCodeHelperService() {
        // 会话记忆
        return AiServices.builder(AiCodeHelperService.class)
                .chatModel(chatModel)
                .chatMemoryProvider(memoryId ->  MessageWindowChatMemory.withMaxMessages(10))
                .build();
    }

    /**
     * req
     * @return
     */
    @Bean
    public AiCodeHelperService aiCodeHelperServiceReq() {
        // 会话记忆
        ChatMemory chatMemory = MessageWindowChatMemory.withMaxMessages(10);
        // 构造AI service
        //RAG 检索增强
        return AiServices.builder(AiCodeHelperService.class)
                .chatModel(chatModel)
                .chatMemory(chatMemory)
                .contentRetriever(contentRetriever) //RAG 检索增强
                .toolProvider(mcpToolProvider) //调用mcp
                .build();
    }

    @Bean("aiCodeHelperServiceStream")
    @Primary
    public AiCodeHelperService aiCodeHelperServiceStream() {
        return streamingService(id -> MessageWindowChatMemory.withMaxMessages(10));
    }

    /** 每个回合单独持有恢复出的窗口，取消后晚到的模型回调也无法改写其他请求的记忆。 */
    public Flux<String> streamTurn(ConversationStore.TurnKey key, String question) {
        return Flux.using(() -> conversations.restore(key),
                memory -> streamingService(id -> memory).chatStream(key.turnId(), question),
                ChatMemory::clear);
    }

    private AiCodeHelperService streamingService(ChatMemoryProvider memories) {
        return AiServices.builder(AiCodeHelperService.class)
                .chatModel(chatModel)
                .streamingChatModel(streamingChatModel)
                .chatMemoryProvider(memories)
                .contentRetriever(contentRetriever) //RAG 检索增强
                .toolProvider(mcpToolProvider) //调用mcp
                .build();
    }




}
