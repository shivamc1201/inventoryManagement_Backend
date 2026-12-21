package com.nector.userservice.auth;

import com.nector.userservice.model.RefreshToken;
import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.RefreshTokenRepository;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThatCode;

/** The refresh-token queries are checked when the application starts, so check them here. No database is used. */
class RefreshTokenQueriesTest {

    @Test
    void handWrittenQueriesMatchTheEntities() {
        Configuration configuration = new Configuration()
                .addAnnotatedClass(UserSession.class)
                .addAnnotatedClass(RefreshToken.class)
                .setProperty("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false");

        try (SessionFactory factory = configuration.buildSessionFactory();
             Session session = factory.openSession()) {
            for (Method method : RefreshTokenRepository.class.getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query != null) {
                    assertThatCode(() -> {
                        if (query.value().startsWith("SELECT")) {
                            session.createSelectionQuery(query.value(), RefreshToken.class);
                        } else {
                            session.createMutationQuery(query.value());
                        }
                    }).as(method.getName()).doesNotThrowAnyException();
                }
            }
        }
    }
}
