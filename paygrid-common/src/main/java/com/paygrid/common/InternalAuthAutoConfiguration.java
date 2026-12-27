package com.paygrid.common;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.beans.factory.annotation.Value;

/** Switches the filter on only when paygrid.security.internal-token is set to something non-empty. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "paygrid.security.internal-token")
public class InternalAuthAutoConfiguration {

    @Bean
    FilterRegistrationBean<InternalAuthFilter> internalAuthFilter(@Value("${paygrid.security.internal-token}") String token) {
        FilterRegistrationBean<InternalAuthFilter> bean = new FilterRegistrationBean<>();
        if (token == null || token.isBlank()) {
            bean.setEnabled(false);          // property present but empty (the ${INTERNAL_TOKEN:} default): no check
            bean.setFilter(new InternalAuthFilter("unused"));
            return bean;
        }
        bean.setFilter(new InternalAuthFilter(token));
        bean.addUrlPatterns("/*");
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return bean;
    }
}
