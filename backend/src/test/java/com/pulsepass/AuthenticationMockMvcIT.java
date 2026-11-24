package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest @AutoConfigureMockMvc
class AuthenticationMockMvcIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) throws Exception {PurchaseIT.database(r);}
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Test void realSecurityFilterChainAndSession() throws Exception {
        var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long user=key.getKey().longValue();
        String username="m"+UUID.randomUUID(),password=UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'USER')",user,username,encoder.encode(password));
            mvc.perform(post("/api/v1/auth/login").param("username",username).param("password",password)).andExpect(status().isUnauthorized());
            var result=mvc.perform(post("/api/v1/auth/login").with(csrf()).param("username",username).param("password",password)).andExpect(status().isNoContent()).andReturn();
            var session=(MockHttpSession)result.getRequest().getSession(false);assertNotNull(session);
            mvc.perform(post("/api/v1/activities").session(session).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
            System.out.println("PHASE42 MOCKMVC real_credentials_login=204 missing_csrf=401 user_admin=403 logout=204");
        } finally {jdbc.update("DELETE FROM user_credentials WHERE user_id=?",user);jdbc.update("DELETE FROM users WHERE id=?",user);}
    }
}
