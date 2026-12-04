package cn.huke.xingji.aicodehelper.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

import java.io.IOException;

/** 同源会话鉴权。私有查询也绑定发起页面的令牌，阻止旧标签页读取后来登录的账号。 */
@Configuration
public class SessionSecurity {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(JdbcTemplate jdbc, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setPasswordEncoder(encoder);
        provider.setUserDetailsService(username -> jdbc.query(
                "SELECT password_hash FROM users WHERE username=?", (rows, index) ->
                        User.withUsername(username).password(rows.getString(1)).roles("USER").build(), username)
                .stream().findFirst().orElseThrow(() -> new UsernameNotFoundException("账号不存在")));
        return new ProviderManager(provider);
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    HttpSessionSecurityContextRepository securityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain travelSecurity(HttpSecurity http, HttpSessionCsrfTokenRepository tokens,
                                       HttpSessionSecurityContextRepository contexts) throws Exception {
        http.securityContext(config -> config.securityContextRepository(contexts))
                .csrf(config -> config.csrfTokenRepository(tokens)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(SessionSecurity::requiresToken))
                .authorizeHttpRequests(config -> config
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/auth/session", "/auth/register", "/auth/login", "/actuator/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(config -> config
                        .authenticationEntryPoint((request, response, failure) -> error(response, 401, "请先登录。"))
                        .accessDeniedHandler((request, response, failure) -> {
                            String path = request.getRequestURI().substring(request.getContextPath().length());
                            boolean anonymousPrivate = SecurityContextHolder.getContext().getAuthentication() == null
                                    && !path.equals("/auth/login") && !path.equals("/auth/register");
                            if (anonymousPrivate) error(response, 401, "请先登录。");
                            else error(response, 403, "会话校验失败，请刷新后重试。");
                        }))
                .requestCache(config -> config.disable())
                .logout(config -> config.disable());
        return http.build();
    }

    private static boolean requiresToken(HttpServletRequest request) {
        if (CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)) return true;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.equals("/auth/session") && !path.equals("/actuator") && !path.startsWith("/actuator/");
    }

    private static void error(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
