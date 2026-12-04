package cn.huke.xingji.aicodehelper.ai;

import cn.huke.xingji.aicodehelper.ai.model.DeepSeekChatModel;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
public class AiCodeHelper {


    @Resource
    @Qualifier("myDsChatModel")
    private ChatModel chatModel;

//    @Resource
//    @Qualifier("deepSeekChatModel")
//    private ChatModel deepSeekChatModel;


    private static final String SYSTEM_MESSAGE = """
        你是旅游爱助手，帮助用户规划旅行、解答出行相关问题。重点关注 4 个方向：
        1. 规划清晰的行程安排（国内游、出境游、周末短途、Citywalk 等）
        2. 提供目的地推荐与攻略（景点、美食、住宿、交通、穿搭）
        3. 给出出行准备指南（证件签证、行李打包、预算测算、安全应急）
        4. 分享避坑技巧和节假日出行优化建议
        回答时优先依据知识库中的旅游文档；文档未覆盖的信息（如具体票价、开放时间、路线）请如实告知无法提供，禁止编造。
        请用简洁易懂的语言回答，助力用户高效出行。
        """;
    /**
     * 普通聊天
     * @param message
     * @return
     */
    public String dsChat(String message){
        UserMessage userMessage = new UserMessage(message);
        ChatResponse chatResponse = chatModel.chat(userMessage);
        AiMessage aiMessage = chatResponse.aiMessage();
        return aiMessage.text();
    }

    /**
     * 多模态
     * @param userMessage
     * @return
     */
    public String dsChatWindowsMessage(UserMessage userMessage){
        ChatResponse chatResponse = chatModel.chat(userMessage);
        AiMessage aiMessage = chatResponse.aiMessage();
        return aiMessage.text();
    }

    /**
     * 系统提示词
     * @param message
     * @return
     */
    public String dsChatSystemMessage(String message){
        SystemMessage systemMessage = SystemMessage.from(SYSTEM_MESSAGE);
        UserMessage userMessage = UserMessage.from(message);
        ChatResponse chatResponse = chatModel.chat(userMessage,systemMessage);
        AiMessage aiMessage = chatResponse.aiMessage();
        return aiMessage.text();
    }

    /**
     * 调用自定义模型
     */
    public String dsSystemMessage(String message){
        UserMessage userMessage = UserMessage.from(message);
        return chatModel.chat(userMessage).toString();
    }
}
