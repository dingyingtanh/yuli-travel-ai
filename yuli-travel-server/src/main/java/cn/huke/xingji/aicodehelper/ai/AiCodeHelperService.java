package cn.huke.xingji.aicodehelper.ai;

import cn.huke.xingji.aicodehelper.ai.guardrail.SafeInputGuardrail;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.guardrail.InputGuardrails;
import reactor.core.publisher.Flux;

import java.util.List;

//@AiService 就能自动创建出服务实例了 记得注释掉之前工厂类的 @Configuration 注解，否则会出现 Bean 冲突
@InputGuardrails({SafeInputGuardrail.class})
public interface AiCodeHelperService {

    @SystemMessage(fromResource = "system-prompt")
    String chat(@MemoryId int memoryId, @UserMessage String message);

    @SystemMessage(fromResource = "system-prompt")
    String chat(@UserMessage String message);

    @SystemMessage(fromResource = "system-prompt")
    Report chatForReport(@UserMessage String message);

    record Report(String name, List<String> suggestionList){}


    @SystemMessage(fromResource = "system-prompt")
    Result<String> chatWithRag(String userMessage);

    Flux<String> chatStream(@MemoryId Object memoryId, @UserMessage String message);
}
