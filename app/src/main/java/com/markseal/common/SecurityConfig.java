package com.markseal.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

@Configuration
public class SecurityConfig {

    /** The app uses no device features; deny them to any script that might run on its pages. */
    static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=()";

    /** Pages may fetch only from this app and from the published statements' host. */
    static String contentSecurityPolicy(PublishingProperties publishing) {
        return "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
                + "connect-src 'self' " + publishing.statementsOrigin() + "; "
                + "object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, PublishingProperties publishing, LoginThrottle loginThrottle)
            throws Exception {
        SimpleUrlAuthenticationSuccessHandler toAdmin = new SimpleUrlAuthenticationSuccessHandler("/admin");
        toAdmin.setAlwaysUseDefaultTargetUrl(true);
        SimpleUrlAuthenticationFailureHandler toLoginError = new SimpleUrlAuthenticationFailureHandler("/login?error");
        http
                .addFilterBefore(new LoginThrottleFilter(loginThrottle), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/", "/login", "/v", "/css/**", "/js/**",
                                "/actuator/health", "/demo", "/api/demo/batch",
                                "/webjars/chart.js/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/verify").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll())
                // /api/verify uses no cookie or session and changes nothing, so CSRF does not apply.
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/verify"))
                .formLogin(form -> form
                        .loginPage("/login")
                        .successHandler((request, response, authentication) -> {
                            loginThrottle.succeeded(request.getRemoteAddr());
                            toAdmin.onAuthenticationSuccess(request, response, authentication);
                        })
                        .failureHandler((request, response, exception) -> {
                            loginThrottle.failed(request.getRemoteAddr());
                            toLoginError.onAuthenticationFailure(request, response, exception);
                        })
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout"))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(contentSecurityPolicy(publishing)))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY)));
        return http.build();
    }

    @Bean
    UserDetailsService userDetailsService(AdminProperties admin) {
        return new InMemoryUserDetailsManager(User.withUsername(admin.username())
                .password(admin.passwordHash())
                .roles("ADMIN")
                .build());
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
