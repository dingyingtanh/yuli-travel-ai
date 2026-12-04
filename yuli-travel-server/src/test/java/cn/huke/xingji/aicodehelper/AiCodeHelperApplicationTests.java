package cn.huke.xingji.aicodehelper;

import cn.huke.xingji.aicodehelper.ai.AiCodeHelper;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.UserMessage;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "YULI_RUN_LIVE_AI_TESTS", matches = "true")
class AiCodeHelperApplicationTests {

    @Resource
    private AiCodeHelper aiCodeHelper;
    /**
     * ds输出聊天内容
     */
    @Test
    void dsChat() {
        aiCodeHelper.dsChat("你好，帮我规划一个周末去杭州的行程");
    }
    /**
     * ds多模态输出聊天内容
     */
    @Test
    void dsChatWindowsModel() {
        UserMessage userMessage = UserMessage.from(
                ImageContent.from("描述图片"),
                ImageContent.from("https://yuli-1363025994.cos.ap-guangzhou.myqcloud.com/cloudVault/image/2026-07-07_ZR153vQh1rB7W7MA.webp")
        );
        aiCodeHelper.dsChatWindowsMessage(userMessage);
    }

    @Test
    void dsChatSystemMessage() {
        aiCodeHelper.dsChatSystemMessage("你好，出境旅游需要准备哪些证件？");
    }
    @Test
    void dsSystemMessage() {
        aiCodeHelper.dsSystemMessage("你好，推荐几个适合冬季旅游的国内目的地");
    }



}
