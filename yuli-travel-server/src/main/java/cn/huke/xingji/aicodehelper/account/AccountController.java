package cn.huke.xingji.aicodehelper.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 账号密码仅用于认证，业务接口根据服务端会话确定用户名。 */
@RestController
@RequestMapping("/auth")
public class AccountController {
    private static final Pattern USERNAME = Pattern.compile("[\\p{L}\\p{N}_.-]{3,64}");
    private final JdbcTemplate jdbc;
    private final AuthenticationManager authenticator;
    private final PasswordEncoder encoder;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository tokens;

    public AccountController(JdbcTemplate jdbc, AuthenticationManager authenticator, PasswordEncoder encoder,
                             HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository tokens) {
        this.jdbc = jdbc;
        this.authenticator = authenticator;
        this.encoder = encoder;
        this.contexts = contexts;
        this.tokens = tokens;
    }

    @GetMapping("/session")
    public SessionState session(Principal principal, CsrfToken csrfToken) {
        return new SessionState(principal == null ? null : principal.getName(), csrfToken.getToken());
    }

    @PostMapping("/register")
    public SessionState register(@RequestBody Credentials credentials, HttpServletRequest request,
                                 HttpServletResponse response) {
        String username = credentials.normalizedUsername();
        try {
            jdbc.update("INSERT INTO users(username,password_hash) VALUES (?,?)", username, encoder.encode(credentials.password()));
        } catch (DuplicateKeyException existing) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该用户名已被使用。");
        }
        return openSession(UsernamePasswordAuthenticationToken.authenticated(username, null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))), request, response);
    }

    @PostMapping("/login")
    public SessionState login(@RequestBody Credentials credentials, HttpServletRequest request, HttpServletResponse response) {
        String username = credentials.normalizedUsername();
        try {
            return openSession(authenticator.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(username, credentials.password())), request, response);
        } catch (AuthenticationException denied) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码错误。");
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        new SecurityContextLogoutHandler().logout(request, response, authentication);
    }

    private SessionState openSession(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        // 切换身份时一并销毁匿名/前账号的会话及其全部请求令牌。
        if (request.getSession(false) != null) request.getSession(false).invalidate();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        CsrfToken token = tokens.generateToken(request);
        tokens.saveToken(token, request, response);
        return new SessionState(authentication.getName(), token.getToken());
    }

    public record SessionState(String username, String csrfToken) { }

    public record Credentials(String username, String password) {
        private String normalizedUsername() {
            String normalized = username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
            if (!USERNAME.matcher(normalized).matches() || normalized.length() > 64) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "用户名需为 3 至 64 位字母、数字、点、下划线或连字符。");
            }
            int bytes = password == null || password.length() > 72 ? -1 : password.getBytes(StandardCharsets.UTF_8).length;
            if (bytes < 8 || bytes > 72 || password.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码长度需为 8 至 72 个 UTF-8 字节。");
            }
            return normalized;
        }
    }
}
