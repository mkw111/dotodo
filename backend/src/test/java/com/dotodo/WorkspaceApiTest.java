package com.dotodo;

import com.dotodo.account.infrastructure.AccountRepository;
import com.dotodo.account.infrastructure.SessionRepository;
import com.dotodo.workspace.WorkspaceDocument;
import com.dotodo.workspace.WorkspaceRepository;
import com.dotodo.workspace.LegacyMigrationRepository;
import com.dotodo.workspace.LegacyWorkspaceMigration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:workspace-test;DB_CLOSE_DELAY=-1","spring.jpa.hibernate.ddl-auto=create-drop"})
@AutoConfigureMockMvc
class WorkspaceApiTest {
    record Login(Cookie cookie, String csrf) {}
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired WorkspaceRepository workspaces;
    @Autowired AccountRepository accounts;
    @Autowired SessionRepository sessions;
    @Autowired LegacyMigrationRepository migrations;

    @BeforeEach void clean() {
        sessions.deleteAll();
        migrations.deleteAll();
        workspaces.deleteAll();
        accounts.deleteAll();
    }

    private Login register(String username) throws Exception {
        String body = "{\"username\":\"" + username + "\",\"password\":\"correct-password\",\"displayName\":\"테스트\",\"remember\":true}";
        var response = mvc.perform(post("/api/auth/register").contentType("application/json").content(body))
            .andExpect(status().isCreated()).andReturn().getResponse();
        String cookie = response.getHeader("Set-Cookie").split(";", 2)[0].split("=", 2)[1];
        String csrf = mapper.readTree(response.getContentAsString()).path("csrfToken").asText();
        return new Login(new Cookie("DOTODO_SESSION", cookie), csrf);
    }

    private ObjectNode load(Login login) throws Exception {
        return (ObjectNode) mapper.readTree(mvc.perform(get("/api/workspace").cookie(login.cookie()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void save(Login login, ObjectNode snapshot) throws Exception {
        mvc.perform(put("/api/workspace").cookie(login.cookie()).header("X-Dotodo-CSRF", login.csrf())
            .contentType("application/json").content(snapshot.toString())).andExpect(status().isOk());
    }

    @Test void requiresLoginAndCsrfAndSeparatesAccounts() throws Exception {
        mvc.perform(get("/api/workspace")).andExpect(status().isUnauthorized());
        Login alice = register("alice");
        Login bob = register("bob");
        ObjectNode snapshot = load(alice);
        ((ObjectNode) snapshot.path("data").path("settings")).put("name", "앨리스");
        mvc.perform(put("/api/workspace").cookie(alice.cookie()).contentType("application/json")
            .content(snapshot.toString())).andExpect(status().isForbidden());
        save(alice, snapshot);
        assertEquals("앨리스", load(alice).path("data").path("settings").path("name").asText());
        assertEquals("나", load(bob).path("data").path("settings").path("name").asText());
        mvc.perform(put("/api/workspace").cookie(alice.cookie()).header("X-Dotodo-CSRF", alice.csrf())
            .contentType("application/json").content(snapshot.toString())).andExpect(status().isConflict());
    }

    @Test void profileLoginLogoutAndWithdrawal() throws Exception {
        Login alice = register("alice");
        mvc.perform(get("/api/auth/me").cookie(alice.cookie())).andExpect(jsonPath("$.username").value("alice"));
        mvc.perform(put("/api/auth/me").cookie(alice.cookie()).header("X-Dotodo-CSRF", alice.csrf())
            .contentType("application/json").content("{\"username\":\"alice2\",\"displayName\":\"새 이름\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("새 이름"));
        mvc.perform(post("/api/auth/login").contentType("application/json")
            .content("{\"username\":\"alice2\",\"password\":\"wrong-password\"}"))
            .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/auth/me").cookie(alice.cookie()).header("X-Dotodo-CSRF", alice.csrf())
            .contentType("application/json").content("{\"confirmation\":\"alice2\",\"password\":\"wrong-password\"}"))
            .andExpect(status().isForbidden());
        load(alice);
        mvc.perform(delete("/api/auth/me").cookie(alice.cookie()).header("X-Dotodo-CSRF", alice.csrf())
            .contentType("application/json").content("{\"confirmation\":\"alice2\",\"password\":\"correct-password\"}"))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/workspace").cookie(alice.cookie())).andExpect(status().isUnauthorized());
        assertEquals(0, accounts.count());
        assertEquals(0, workspaces.count());
    }

    @Test void passwordChangeRevokesOldSessionsAndNativeBearerUsesOwnWorkspace() throws Exception {
        Login alice = register("alice");
        String responseBody = mvc.perform(post("/api/auth/login").header("X-Dotodo-Native", "1")
            .contentType("application/json")
            .content("{\"username\":\"alice\",\"password\":\"correct-password\",\"remember\":true}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String bearer = mapper.readTree(responseBody).path("token").asText();
        assertFalse(bearer.isBlank());
        mvc.perform(get("/api/workspace").header("Authorization", "Bearer " + bearer))
            .andExpect(status().isOk());
        mvc.perform(put("/api/auth/me").cookie(alice.cookie()).header("X-Dotodo-CSRF", alice.csrf())
            .contentType("application/json")
            .content("{\"newPassword\":\"replacement-password\",\"currentPassword\":\"correct-password\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/workspace").header("Authorization", "Bearer " + bearer))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/workspace").cookie(alice.cookie()))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType("application/json")
            .content("{\"username\":\"alice\",\"password\":\"replacement-password\"}"))
            .andExpect(status().isOk());
    }

    @Test void legacyWorkspaceIsRetainedButNeverAssignedAutomatically() throws Exception {
        workspaces.save(new WorkspaceDocument("personal", "{\"legacy\":true}"));
        Login alice = register("alice");
        assertEquals(0, load(alice).path("data").path("tasks").size());
        assertTrue(workspaces.findById("personal").isPresent());
    }

    @Test void explicitLegacyMigrationCopiesWithoutDeletingSource() throws Exception {
        Login owner = register("owner");
        ObjectNode legacy = load(owner);
        ((ObjectNode) legacy.path("data").path("settings")).put("name", "기존 데이터");
        workspaces.saveAndFlush(new WorkspaceDocument("personal", legacy.path("data").toString()));
        new LegacyWorkspaceMigration("owner", accounts, workspaces, migrations, mapper)
            .run(new DefaultApplicationArguments());
        assertEquals("기존 데이터", load(owner).path("data").path("settings").path("name").asText());
        assertTrue(workspaces.findById("personal").isPresent());
        assertTrue(migrations.findById("personal").isPresent());
        mvc.perform(delete("/api/auth/me").cookie(owner.cookie()).header("X-Dotodo-CSRF", owner.csrf())
            .contentType("application/json").content("{\"confirmation\":\"owner\",\"password\":\"correct-password\"}"))
            .andExpect(status().isNoContent());
        assertTrue(migrations.findById("personal").isEmpty());
        assertTrue(workspaces.findById("personal").isPresent());
    }

    @Test void widgetUsesOnlyTheAuthenticatedWorkspace() throws Exception {
        Login alice = register("alice");
        Login bob = register("bob");
        ObjectNode snapshot = load(alice);
        ObjectNode task = ((com.fasterxml.jackson.databind.node.ArrayNode) snapshot.path("data").path("tasks")).addObject();
        task.put("id", "daily").put("title", "매일 하기").put("notes", "").put("listId", "work")
            .put("date", "2026-11-18").put("time", "09:00").put("priority", 1).put("repeat", "daily")
            .put("completed", false).putNull("completedAt").putNull("deletedAt")
            .put("createdAt", "2026-11-18T00:00:00Z").put("order", 1).putArray("tags");
        task.putArray("checklist");
        save(alice, snapshot);
        mvc.perform(get("/api/workspace/widget?day=2026-11-19").cookie(alice.cookie()).header("X-Dotodo-Widget", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.tasks.length()").value(2));
        mvc.perform(get("/api/workspace/widget?day=2026-11-19").cookie(bob.cookie()).header("X-Dotodo-Widget", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.tasks.length()").value(0));
    }
}
