package com.theeverthread.foundation.internal.security;

import com.theeverthread.foundation.internal.http.ApiEnvelope;
import com.theeverthread.identity.api.service.IdentityService;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.*;
import org.springframework.security.web.context.*;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.csrf.*;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;

@Configuration
@EnableScheduling
class SecurityConfiguration {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwords() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    SecurityContextRepository contexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    CsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionStrategy(CsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(
                List.of(
                        new ChangeSessionIdAuthenticationStrategy(),
                        new CsrfAuthenticationStrategy(csrf)));
    }

    @Bean
    AuthenticationManager authentication(IdentityService identity, PasswordEncoder passwords) {
        var provider =
                new DaoAuthenticationProvider(
                        email -> {
                            var account = identity.credentials(email);
                            if (account == null || account.passwordHash().startsWith("!oauth:"))
                                throw new UsernameNotFoundException("Invalid credentials");
                            return User.withUsername(account.email())
                                    .password(account.passwordHash())
                                    .disabled(!account.active())
                                    .authorities(
                                            "ROLE_"
                                                    + (account.accessRole() == null
                                                            ? "PENDING"
                                                            : account.accessRole()))
                                    .build();
                        });
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }

    @Bean
    SecurityFilterChain security(
            HttpSecurity http,
            JsonMapper mapper,
            SecurityContextRepository contexts,
            CsrfTokenRepository csrf,
            RefreshSessions refresh,
            IdentityService identity,
            SocialLoginHandler socialLogin,
            SocialOidcUsers socialOidcUsers)
            throws Exception {
        return http.sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .securityContext(context -> context.securityContextRepository(contexts))
                .csrf(
                        config ->
                                config.csrfTokenRepository(csrf)
                                        .ignoringRequestMatchers(
                                                PathPatternRequestMatcher.withDefaults()
                                                        .matcher(
                                                                HttpMethod.POST,
                                                                "/api/webhooks/resend")))
                .requestCache(cache -> cache.disable())
                .oauth2Login(
                        oauth ->
                                oauth.loginPage("/login")
                                        .securityContextRepository(
                                                new NullSecurityContextRepository())
                                        .authorizationEndpoint(
                                                endpoint ->
                                                        endpoint.baseUri(
                                                                "/api/auth/oauth/authorize"))
                                        .redirectionEndpoint(
                                                endpoint ->
                                                        endpoint.baseUri(
                                                                "/api/auth/oauth/callback/*"))
                                        .userInfoEndpoint(
                                                endpoint ->
                                                        endpoint.oidcUserService(socialOidcUsers))
                                        .successHandler(socialLogin)
                                        .failureHandler(
                                                (request, response, failure) ->
                                                        response.sendRedirect(
                                                                "/login?social=PROVIDER_AUTHENTICATION_FAILED")))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                HttpMethod.GET,
                                                "/api/status",
                                                "/actuator/health",
                                                "/actuator/health/liveness",
                                                "/actuator/health/readiness",
                                                "/api/auth/csrf",
                                                "/api/auth/social/providers",
                                                "/api/auth/social/pending",
                                                "/api/auth/oauth/authorize/*",
                                                "/api/auth/oauth/callback/*")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/webhooks/resend",
                                                "/api/registration",
                                                "/api/registration/resend",
                                                "/api/registration/status",
                                                "/api/registration/verify",
                                                "/api/auth/invitation/preview",
                                                "/api/auth/invitation/accept",
                                                "/api/auth/login",
                                                "/api/auth/refresh")
                                        .permitAll()
                                        .requestMatchers("/api/workspaces", "/api/workspaces/*")
                                        .authenticated()
                                        .requestMatchers("/actuator/**")
                                        .access(
                                                (authentication, context) ->
                                                        new AuthorizationDecision(false))
                                        .requestMatchers(HttpMethod.POST, "/api/auth/social/link")
                                        .authenticated()
                                        .requestMatchers(HttpMethod.GET, "/api/auth/me")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/invitations",
                                                "/api/invitations/status",
                                                "/api/invitations/*/resend")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.GET,
                                                "/api/invitations",
                                                "/api/invitations/sent",
                                                "/api/invitations/members")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.GET,
                                                "/api/knowledge/tickets",
                                                "/api/knowledge/tickets/*")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.GET, "/api/knowledge/chat-reviews/*")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.POST, "/api/knowledge/chat-reviews/*/publish")
                                        .authenticated()
                                        .requestMatchers(HttpMethod.DELETE, "/api/knowledge/tickets/labels")
                                        .authenticated()
                                        .requestMatchers(HttpMethod.PUT, "/api/knowledge/tickets/*")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/knowledge/tickets",
                                                "/api/knowledge/tickets/labels",
                                                "/api/knowledge/tickets/ask",
                                                "/api/knowledge/tickets/refine")
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll())
                .logout(
                        logout ->
                                logout.logoutUrl("/api/auth/logout")
                                        .deleteCookies("JSESSIONID")
                                        .addLogoutHandler(
                                                (request, response, auth) -> {
                                                    refresh.revoke(request);
                                                    refresh.write(response, null);
                                                })
                                        .logoutSuccessHandler(
                                                (request, response, auth) ->
                                                        response.setStatus(204)))
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(
                                                (request, response, exception) ->
                                                        failure(
                                                                response,
                                                                mapper,
                                                                401,
                                                                "AUTHENTICATION_REQUIRED",
                                                                "Please log in to continue."))
                                        .accessDeniedHandler(
                                                (request, response, exception) ->
                                                        failure(
                                                                response,
                                                                mapper,
                                                                403,
                                                                exception instanceof CsrfException
                                                                        ? "CSRF_INVALID"
                                                                        : "ACCESS_DENIED",
                                                                "Access is denied.")))
                .build();
    }

    private void failure(
            HttpServletResponse response,
            JsonMapper mapper,
            int status,
            String code,
            String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), ApiEnvelope.failure(code, message));
    }
}
