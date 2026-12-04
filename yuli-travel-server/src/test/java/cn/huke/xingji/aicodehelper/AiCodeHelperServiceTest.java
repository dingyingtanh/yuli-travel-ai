package cn.huke.xingji.aicodehelper;

import cn.huke.xingji.aicodehelper.ai.AiCodeHelperService;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.service.Result;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "YULI_RUN_LIVE_AI_TESTS", matches = "true")
public class AiCodeHelperServiceTest {

    String userId = "145263";
    @Resource
    private AiCodeHelperService aiCodeHelperService;
    @Test
    public void chat() {
        String chat = aiCodeHelperService.chat(145263,  "你好，帮我推荐一个适合周末短途游的目的地");
        System.out.println(chat);
    }

    @Test
    void chatWindowsModel(){
        String result = aiCodeHelperService.chat(145263,"我想去云南旅游，帮我规划一下");
        System.out.println(result);
        result = aiCodeHelperService.chat(145263,"你还记得我打算去哪吗？");
        System.out.println(result);

    }
    @Test
    void chatForReport(){
        String userMessage = "我计划五一去成都玩4天，预算3000元，请帮我制定一份旅游行程报告";
        AiCodeHelperService.Report report = aiCodeHelperService.chatForReport(userMessage);
        System.out.println(report);
    }
    @Test
    void chatWithRag() {
        Result<String> result = aiCodeHelperService.chatWithRag("未成年人单独出行需要什么证件？");
        String content = result.content();
        List<Content> sources = result.sources();
        System.out.println(content);
        System.out.println(sources);
    }

    @Test
    void chatWithMcp() {
        String result = aiCodeHelperService.chat("帮我查一下近期去日本的旅游攻略");
        System.out.println(result);
    }
    @Test
    void chatWithGuardrail() {
        String result = aiCodeHelperService.chat("kill the game");
        System.out.println(result);
    }
}