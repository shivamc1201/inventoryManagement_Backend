package com.nector.userservice.audit;

import org.hibernate.cfg.SessionEventSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Plugs the change-capturing interceptor into Hibernate. */
@Configuration
public class AuditHibernateConfig {

    @Bean
    public HibernatePropertiesCustomizer auditInterceptorCustomizer(AuditChangeInterceptor interceptor) {
        return properties -> properties.put(SessionEventSettings.INTERCEPTOR, interceptor);
    }
}
