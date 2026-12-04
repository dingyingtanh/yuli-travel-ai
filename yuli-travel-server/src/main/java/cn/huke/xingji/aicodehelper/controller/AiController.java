package cn.huke.xingji.aicodehelper.controller;

import cn.huke.xingji.aicodehelper.ai.AiCodeHelperService;
import cn.huke.xingji.aicodehelper.ai.AiCodeHelperServiceFactory;
import cn.huke.xingji.aicodehelper.chat.ConversationStore;
import cn.huke.xingji.aicodehelper.chat.ConversationStore.Conversation;
import cn.huke.xingji.aicodehelper.chat.ConversationStore.Turn;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.security.Principal;
import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/ai")
public class AiController {

    @Resource
    private AiCodeHelperService aiCodeHelperServiceStream;

    @Resource
    private ConversationStore conversations;

    @Resource
    private AiCodeHelperServiceFactory aiServices;

    public record TurnRequest(String message) { }

    @GetMapping("/conversations")
    public List<Conversation> list(Principal principal) {
        return conversations.list(principal.getName());
    }

    @PostMapping("/conversations")
    public Conversation create(Principal principal) {
        return conversations.create(principal.getName());
    }

    @GetMapping("/conversations/{id}/turns")
    public List<Turn> history(Principal principal, @PathVariable String id) {
        return conversations.turns(principal.getName(), id);
    }

    /** 仅从认证会话取得账号。内容提交到数据库之后，客户端才会收到完成事件。 */
    @PostMapping(value = "/conversations/{id}/turns", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> send(Principal principal, HttpServletRequest request,
            @PathVariable String id, @RequestBody TurnRequest input) {
        if (input == null || input.message() == null || input.message().isBlank() || input.message().length() > 4000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 4000 字的旅行问题。");
        }
        String owner = principal.getName();
        HttpSession session = request.getSession(false);
        requireSession(session, owner);
        String question = input.message().strip();
        var key = conversations.begin(owner, id, question);
        var answer = new StringBuilder();
        return Flux.defer(() -> {
                    requireSession(session, owner);
                    return aiServices.streamTurn(key, question);
                })
                .timeout(Duration.ofSeconds(90))
                .map(chunk -> {
                    requireSession(session, owner);
                    if (answer.length() + (long) chunk.length() > 80000) {
                        throw new IllegalStateException("回复过长。");
                    }
                    answer.append(chunk);
                    return textEvent(chunk);
                })
                .concatWith(Mono.fromSupplier(() -> {
                    requireSession(session, owner);
                    String completedAnswer = answer.toString();
                    if (completedAnswer.isBlank()) {
                        throw new IllegalStateException("没有收到回复。");
                    }
                    conversations.finish(key, completedAnswer);
                    return doneEvent();
                }))
                .doOnCancel(() -> conversations.finish(key, null))
                .doOnError(error -> conversations.finish(key, null))
                .onErrorMap(error -> new IllegalStateException("CHAT_STREAM_FAILED"));
    }

    /** 检查生成期间的退出或换号，使后到分片不能以过期登录身份提交。 */
    private void requireSession(HttpSession session, String owner) {
        if (session != null) {
            try {
                Object stored = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
                if (stored instanceof SecurityContext context && context.getAuthentication() != null
                        && context.getAuthentication().isAuthenticated()
                        && owner.equals(context.getAuthentication().getName())) {
                    return;
                }
            } catch (IllegalStateException expired) {
                // Servlet 在退出或过期后会使原会话失效。
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录。");
    }

    /** 供内部代码兼容使用，公开聊天使用账号所属的对话接口。 */
    public Flux<ServerSentEvent<String>> chat(int memoryId, String message) {
        return Flux.defer(() -> aiCodeHelperServiceStream.chatStream(memoryId, message))
                .map(this::textEvent)
                .onErrorMap(error -> new IllegalStateException(
                        "CHAT_STREAM_FAILED (" + error.getClass().getSimpleName() + ")"));
    }

    public Flux<ServerSentEvent<String>> chat(int memoryId, String message, boolean completionEvent) {
        var chunks = chat(memoryId, message);
        return completionEvent ? chunks.concatWithValues(doneEvent()) : chunks;
    }

    private ServerSentEvent<String> doneEvent() {
        return ServerSentEvent.<String>builder("done").event("done").build();
    }

    // Spring MVC 的 data: 后没有分隔空格，保护正文中每行的第一个空格。
    private ServerSentEvent<String> textEvent(String chunk) {
        String padded = chunk.startsWith(" ") ? " " + chunk : chunk;
        return ServerSentEvent.<String>builder(padded.replace("\n ", "\n  ")).build();
    }
}
