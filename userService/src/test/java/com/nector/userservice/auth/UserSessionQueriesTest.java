package com.nector.userservice.auth;

import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.UserSessionRepository;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThatCode;

/** Spring checks these queries only when the application starts, so check them here. No database is used. */
class UserSessionQueriesTest {

    @Test
    void handWrittenQueriesMatchTheEntity() {
        Configuration configuration = new Configuration()
                .addAnnotatedClass(UserSession.class)
                .setProperty("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false");

        try (SessionFactory factory = configuration.buildSessionFactory();
             Session session = factory.openSession()) {
            for (Method method : UserSessionRepository.class.getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query != null) {
                    assertThatCode(() -> {
                        if (query.value().startsWith("UPDATE")) {
                            session.createMutationQuery(query.value());
                        } else {
                            session.createSelectionQuery(query.value(), UserSession.class);
                        }
                    })
                            .as(method.getName())
                            .doesNotThrowAnyException();
                }
            }
        }
    }
}
