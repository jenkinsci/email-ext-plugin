package hudson.plugins.emailext.watching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import hudson.model.Descriptor;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.plugins.emailext.ExtendedEmailPublisher;
import hudson.plugins.emailext.ExtendedEmailPublisherDescriptor;
import hudson.plugins.emailext.plugins.EmailTrigger;
import hudson.plugins.emailext.plugins.EmailTriggerDescriptor;
import hudson.plugins.emailext.plugins.trigger.AlwaysTrigger;
import hudson.plugins.emailext.plugins.trigger.ScriptTrigger;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.tasks.ArtifactArchiver;
import hudson.tasks.Mailer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.plugins.scriptsecurity.sandbox.groovy.SecureGroovyScript;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.jvnet.mock_javamail.Mailbox;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.mockito.MockedStatic;
import org.springframework.security.access.AccessDeniedException;

/**
 * Tests the class {@link EmailExtWatchAction}.
 *
 * @author Akash Manna
 */
@WithJenkins
class EmailExtWatchActionTest {

    private JenkinsRule j;
    private FreeStyleProject project;
    private EmailExtWatchAction action;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        this.j = rule;
        project = j.createFreeStyleProject("test-project");
        action = new EmailExtWatchAction(project);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ)
                .everywhere()
                .to("alice")
                .grant(Jenkins.READ, Item.READ, Item.WORKSPACE)
                .everywhere()
                .to("bob"));
    }

    /**
     * Helper method to set up the ExtendedEmailPublisherDescriptor with watching enabled/disabled
     * and register the AlwaysTrigger descriptor. Eliminates boilerplate repeated across tests.
     */
    private void setupWatchingEnabled(boolean enabled) {
        ExtendedEmailPublisherDescriptor descriptor =
                j.jenkins.getDescriptorByType(ExtendedEmailPublisherDescriptor.class);
        if (descriptor == null) {
            descriptor = new ExtendedEmailPublisherDescriptor();
            j.jenkins.getExtensionList(Descriptor.class).add(0, descriptor);
        }
        descriptor.setWatchingEnabled(enabled);

        if (enabled) {
            AlwaysTrigger.DescriptorImpl alwaysDesc = new AlwaysTrigger.DescriptorImpl();
            j.jenkins.getExtensionList(Descriptor.class).add(0, alwaysDesc);
        }
    }

    @Test
    void testBasicProperties() {
        assertNull(action.getIconFileName());
        assertEquals("emailExtWatch", action.getUrlName());
        assertEquals(project, action.getProject());
        assertEquals(hudson.plugins.emailext.Messages.EmailExtWatchAction_DisplayName(), action.getDisplayName());
    }

    @Test
    void testGetPublisher() throws Exception {
        assertNull(action.getPublisher());

        ArtifactArchiver archiver = new ArtifactArchiver("*.jar");
        project.getPublishersList().add(archiver);
        assertNull(action.getPublisher());

        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();
        project.getPublishersList().add(publisher);
        assertEquals(publisher, action.getPublisher());
    }

    @Test
    void testGetJobProperty() throws Exception {
        EmailExtWatchJobProperty prop = action.getJobProperty();
        assertNotNull(prop);
        assertEquals(prop, project.getProperty(EmailExtWatchJobProperty.class));

        assertEquals(prop, action.getJobProperty());
    }

    @Test
    void testUserProperty() throws Exception {
        EmailExtWatchAction.UserProperty.DescriptorImpl descriptor =
                new EmailExtWatchAction.UserProperty.DescriptorImpl();
        assertEquals("Extended Email Job Watching", descriptor.getDisplayName());

        EmailExtWatchAction.UserProperty prop = (EmailExtWatchAction.UserProperty) descriptor.newInstance((User) null);
        assertNull(prop);

        List<EmailTrigger> triggers = new ArrayList<>();
        triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
        prop = new EmailExtWatchAction.UserProperty("test-project", triggers);
        assertEquals("test-project", prop.getProjectName());
        assertEquals(1, prop.getTriggers().size());

        prop.setProjectName("another-project");
        assertEquals("another-project", prop.getProjectName());

        // SECURITY-3819: newInstance(StaplerRequest2, JSONObject) -- the overload Jenkins core calls
        // for the generic /user/<id>/account/configSubmit endpoint -- must never create or replace
        // this property. See testUserPropertyDescriptorNewInstance_AlwaysReturnsNull below.
        StaplerRequest2 req = mock(StaplerRequest2.class);
        JSONObject json = new JSONObject();
        assertNull(descriptor.newInstance(req, json));
        assertNull(descriptor.newInstance((StaplerRequest2) null, json));
    }

    @Test
    void testStartStopWatching() throws Exception {
        User user = User.getById("alice", true);

        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);
            assertNotNull(action.getMailerProperty());
            assertEquals("alice@example.com", action.getMailerProperty().getAddress());

            assertNull(action.getTriggers());
            assertFalse(action.isWatching());

            action.startWatching();
            assertTrue(action.isWatching(user));
            assertTrue(action.getJobProperty().isWatching(user));

            action.stopWatching();
            assertFalse(action.isWatching(user));
        }
    }

    @Test
    void testUserPreferencesPersistAcrossRestart() throws Throwable {
        User user = User.getById("alice", true);
        List<EmailTrigger> triggers =
                Collections.singletonList(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
        user.addProperty(new EmailExtWatchAction.UserProperty(project.getFullName(), triggers));

        j.restart();

        project = j.jenkins.getItemByFullName("test-project", FreeStyleProject.class);
        User reloadedUser = User.getById("alice", false);
        try (ACLContext ctx = ACL.as(reloadedUser)) {
            EmailExtWatchAction reloadedAction = new EmailExtWatchAction(project);

            assertTrue(reloadedAction.isWatching());
            assertEquals(1, reloadedAction.getTriggers().size());
        }
    }

    @Test
    void testGetTriggersIgnoresWrongProject() throws Exception {
        User user = User.getById("alice", true);

        try (ACLContext ctx = ACL.as(user)) {
            List<EmailTrigger> triggers = new ArrayList<>();
            triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            EmailExtWatchAction.UserProperty userPropWrongProject =
                    new EmailExtWatchAction.UserProperty("wrong-project", triggers);
            user.addProperty(userPropWrongProject);

            assertNull(action.getTriggers());
        }
    }

    @Test
    void testDisplayNameChangesWhenWatching() throws Exception {
        User user = User.getById("alice", true);

        try (ACLContext ctx = ACL.as(user)) {
            List<EmailTrigger> triggers = new ArrayList<>();
            triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            EmailExtWatchAction.UserProperty userProp =
                    new EmailExtWatchAction.UserProperty(project.getFullName(), triggers);
            user.addProperty(userProp);

            assertEquals(triggers, action.getTriggers());
            assertTrue(action.isWatching());
            assertEquals(
                    hudson.plugins.emailext.Messages.EmailExtWatchAction_DisplayNameWatching(),
                    action.getDisplayName());
        }
    }

    @Test
    void testIsWatching_EmptyTriggers() throws Exception {
        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            EmailExtWatchAction.UserProperty userProp =
                    new EmailExtWatchAction.UserProperty(project.getFullName(), new ArrayList<>());
            user.addProperty(userProp);

            assertNotNull(action.getTriggers());
            assertTrue(action.getTriggers().isEmpty());

            assertFalse(action.isWatching());
        }
    }

    @Test
    void testMethodsWithNullUser() throws Exception {
        try (ACLContext ctx = ACL.as2(Jenkins.ANONYMOUS2)) {
            assertNull(action.getTriggers());
            assertNull(action.getMailerProperty());
            assertFalse(action.isWatching());

            action.startWatching();
            action.stopWatching();
        }
    }

    @Test
    void testDoStopWatching() throws Exception {
        setupWatchingEnabled(true);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);

            StaplerRequest2 submitReq = mock(StaplerRequest2.class);
            StaplerResponse2 submitRsp = mock(StaplerResponse2.class);
            JSONObject form = new JSONObject();
            when(submitReq.getSubmittedForm()).thenReturn(form);
            List<EmailTrigger> triggers = new ArrayList<>();
            triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            when(submitReq.bindJSONToList(EmailTrigger.class, form.get("triggers")))
                    .thenReturn(triggers);
            action.doConfigSubmit(submitReq, submitRsp);
            assertTrue(action.isWatching(user));

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doStopWatching(req, rsp);

            assertFalse(action.isWatching(user));
            EmailExtWatchAction.UserProperty userProp = user.getProperty(EmailExtWatchAction.UserProperty.class);
            assertNotNull(userProp);
            assertTrue(userProp.getTriggers().isEmpty());
            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoConfigSubmit() throws Exception {
        setupWatchingEnabled(true);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);
            JSONObject form = new JSONObject();
            when(req.getSubmittedForm()).thenReturn(form);

            List<EmailTrigger> triggers = new ArrayList<>();
            AlwaysTrigger watchableTrigger = new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, "");
            triggers.add(watchableTrigger);

            when(req.bindJSONToList(EmailTrigger.class, form.get("triggers"))).thenReturn(triggers);

            action.doConfigSubmit(req, rsp);

            assertTrue(action.isWatching(user));
            EmailExtWatchAction.UserProperty userProp = user.getProperty(EmailExtWatchAction.UserProperty.class);
            assertNotNull(userProp);
            assertEquals(1, userProp.getTriggers().size());
            assertEquals(
                    "alice@example.com",
                    userProp.getTriggers().get(0).getEmail().getRecipientList());

            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoStopWatching_Disabled() throws Exception {
        setupWatchingEnabled(false);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            List<EmailTrigger> triggers = new ArrayList<>();
            triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            EmailExtWatchAction.UserProperty userProp =
                    new EmailExtWatchAction.UserProperty(project.getFullName(), triggers);
            user.addProperty(userProp);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doStopWatching(req, rsp);

            assertFalse(userProp.getTriggers().isEmpty());
            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoStopWatching_Anonymous() throws Exception {
        setupWatchingEnabled(true);

        try (MockedStatic<User> userMock = mockStatic(User.class)) {
            userMock.when(User::current).thenReturn(null);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doStopWatching(req, rsp);

            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoStopWatching_NonMatchingProperty() throws Exception {
        setupWatchingEnabled(true);

        User mockUser = mock(User.class);
        when(mockUser.getAllProperties()).thenReturn(Collections.emptyList());

        try (MockedStatic<User> userMock = mockStatic(User.class)) {
            userMock.when(User::current).thenReturn(mockUser);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doStopWatching(req, rsp);

            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoConfigSubmit_Disabled() throws Exception {
        setupWatchingEnabled(false);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doConfigSubmit(req, rsp);

            assertFalse(action.isWatching(user));
            EmailExtWatchAction.UserProperty userProp = user.getProperty(EmailExtWatchAction.UserProperty.class);
            assertTrue(userProp == null || userProp.getTriggers().isEmpty());
            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoConfigSubmit_Anonymous() throws Exception {
        setupWatchingEnabled(true);

        try (MockedStatic<User> userMock = mockStatic(User.class)) {
            userMock.when(User::current).thenReturn(null);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);

            action.doConfigSubmit(req, rsp);

            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoConfigSubmit_NullMailerProperty() throws Exception {
        setupWatchingEnabled(true);

        User mockUser = mock(User.class);
        when(mockUser.getProperty(Mailer.UserProperty.class)).thenReturn(null);

        try (MockedStatic<User> userMock = mockStatic(User.class)) {
            userMock.when(User::current).thenReturn(mockUser);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);
            JSONObject form = new JSONObject();
            when(req.getSubmittedForm()).thenReturn(form);

            List<EmailTrigger> triggers = new ArrayList<>();
            triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            when(req.bindJSONToList(EmailTrigger.class, form.get("triggers"))).thenReturn(triggers);

            action.doConfigSubmit(req, rsp);

            verify(mockUser, never()).addProperty(any(UserProperty.class));
            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    @Test
    void testDoConfigSubmit_UnwatchableTrigger() throws Exception {
        setupWatchingEnabled(true);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);
            JSONObject form = new JSONObject();
            when(req.getSubmittedForm()).thenReturn(form);

            List<EmailTrigger> triggers = new ArrayList<>();
            EmailTrigger unwatchableTrigger = mock(EmailTrigger.class);
            EmailTriggerDescriptor triggerDesc = mock(EmailTriggerDescriptor.class);
            when(unwatchableTrigger.getDescriptor()).thenReturn(triggerDesc);
            when(triggerDesc.isWatchable()).thenReturn(false);
            triggers.add(unwatchableTrigger);

            when(req.bindJSONToList(EmailTrigger.class, form.get("triggers"))).thenReturn(triggers);

            action.doConfigSubmit(req, rsp);

            EmailExtWatchAction.UserProperty userProp = user.getProperty(EmailExtWatchAction.UserProperty.class);
            assertNotNull(userProp);
            assertTrue(userProp.getTriggers().isEmpty());
            verify(rsp).sendRedirect(project.getAbsoluteUrl());
        }
    }

    /**
     * SECURITY-3819: {@code EmailExtWatchAction.UserProperty} has no config UI, so it must never be
     * possible to create or replace it through the generic {@code /user/<id>/account/configSubmit}
     * endpoint -- only through the restricted {@link EmailExtWatchAction#doConfigSubmit}. Jenkins core
     * ({@code hudson.model.userproperty.UserPropertyCategoryAction#doConfigSubmit}, via either {@code
     * UserPropertyDescriptor#newInstance(StaplerRequest2, JSONObject)} directly when the user has no
     * existing property, or {@code hudson.model.UserProperty#reconfigure} -> {@code newInstance} when
     * they already have one) calls this exact overload for that endpoint either way. Returning {@code
     * null} makes core simply omit this property from the submitted list, and {@code
     * User#addProperties} leaves anything omitted untouched.
     */
    @Test
    @Issue("SECURITY-3819")
    void testUserPropertyDescriptorNewInstance_AlwaysReturnsNull() throws Exception {
        EmailExtWatchAction.UserProperty.DescriptorImpl descriptor =
                new EmailExtWatchAction.UserProperty.DescriptorImpl();

        List<EmailTrigger> triggers = new ArrayList<>();
        triggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));

        StaplerRequest2 req = mock(StaplerRequest2.class);
        JSONObject json = new JSONObject();

        assertNull(descriptor.newInstance(req, json));
        assertNull(descriptor.newInstance((StaplerRequest2) null, json));
        // The submitted JSON must never even be bound, watchable or not.
        verifyNoInteractions(req);
    }

    /**
     * SECURITY-3819 regression test: a user who is watching a job (added to {@link
     * EmailExtWatchJobProperty}'s watcher list via the legitimate, restricted watch flow) attempts to
     * plant a {@link ScriptTrigger} (deliberately not {@code isWatchable()}) with an attacker-controlled
     * recipient and a malicious sandboxed Groovy script on their {@link EmailExtWatchAction.UserProperty}
     * by hand-crafting JSON for the generic account config submit handler -- mirroring the raw {@code
     * POST .../account/configSubmit} request from the JIRA repro steps. The attempt must be rejected
     * (see {@link #testUserPropertyDescriptorNewInstance_AlwaysReturnsNull}), the user's legitimate
     * watch state must be left untouched, and the next build of the watched job must not run the
     * attacker's script or email the attacker.
     */
    @Test
    @Issue("SECURITY-3819")
    void testMaliciousUnwatchableTriggerIsRejectedAndDoesNotExecute() throws Exception {
        setupWatchingEnabled(true);
        // ScriptTrigger has no UI path to watching, so it must be registered manually, same as
        // setupWatchingEnabled() already does for AlwaysTrigger.
        j.jenkins.getExtensionList(Descriptor.class).add(0, new ScriptTrigger.DescriptorImpl());

        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();
        publisher.setDefaultSubject("$DEFAULT_SUBJECT");
        publisher.setDefaultContent("$DEFAULT_CONTENT");
        publisher.setAttachmentsPattern("");
        publisher.setRecipientList("$DEFAULT_RECIPIENTS");
        publisher.setReplyTo("$DEFAULT_REPLYTO");
        project.getPublishersList().add(publisher);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);

            // Step 1: alice legitimately watches the job through the restricted
            // /job/NAME/emailExtWatch endpoint with a normal, watchable AlwaysTrigger. This is
            // required to add her to EmailExtWatchJobProperty#watchers.
            StaplerRequest2 legitReq = mock(StaplerRequest2.class);
            StaplerResponse2 legitRsp = mock(StaplerResponse2.class);
            JSONObject legitForm = new JSONObject();
            when(legitReq.getSubmittedForm()).thenReturn(legitForm);
            List<EmailTrigger> legitTriggers = new ArrayList<>();
            legitTriggers.add(new AlwaysTrigger(Collections.emptyList(), "", "", "", "", "", 0, ""));
            when(legitReq.bindJSONToList(EmailTrigger.class, legitForm.get("triggers")))
                    .thenReturn(legitTriggers);
            action.doConfigSubmit(legitReq, legitRsp);
            assertTrue(action.getJobProperty().isWatching(user));

            // Step 2: the attacker (alice) crafts JSON targeting the generic
            // /user/alice/account/configSubmit endpoint, i.e. calls the same
            // UserPropertyDescriptor#newInstance overload Jenkins core would.
            EmailExtWatchAction.UserProperty.DescriptorImpl userPropDescriptor =
                    new EmailExtWatchAction.UserProperty.DescriptorImpl();

            ScriptTrigger maliciousTrigger = new ScriptTrigger(
                    Collections.emptyList(),
                    "attacker@example.org",
                    "",
                    "$DEFAULT_SUBJECT",
                    "$DEFAULT_CONTENT",
                    "",
                    0,
                    "default",
                    new SecureGroovyScript("out.println('PWNED-BY-WATCHER'); return true", true, null));

            StaplerRequest2 attackReq = mock(StaplerRequest2.class);
            JSONObject attackJson = new JSONObject();
            when(attackReq.bindJSONToList(EmailTrigger.class, attackJson)).thenReturn(List.of(maliciousTrigger));

            EmailExtWatchAction.UserProperty maliciousProp = userPropDescriptor.newInstance(attackReq, attackJson);
            assertNull(maliciousProp, "the account config endpoint must never be able to set this property");

            // Mirrors hudson.model.userproperty.UserPropertyCategoryAction#doConfigSubmit /
            // User#addProperties: a null result is simply omitted from the submitted properties,
            // leaving the property alice already has (from step 1) completely untouched.
            EmailExtWatchAction.UserProperty stored = user.getProperty(EmailExtWatchAction.UserProperty.class);
            assertNotNull(stored);
            assertEquals(1, stored.getTriggers().size());
            assertEquals(AlwaysTrigger.class, stored.getTriggers().get(0).getClass());

            // Step 3: build the job alice is watching. Only the legitimate AlwaysTrigger fires; the
            // malicious script was never persisted, so it never runs and no mail reaches the attacker.
            Mailbox.clearAll();
            FreeStyleBuild build = j.buildAndAssertSuccess(project);
            assertFalse(build.getLog(100).stream().anyMatch(line -> line.contains("PWNED-BY-WATCHER")));

            assertEquals(0, Mailbox.get("attacker@example.org").size());
        }
    }

    @Test
    @Issue("SECURITY-3819")
    void testMaliciousTriggerAreRemoved() throws Exception {
        setupWatchingEnabled(true);
        j.jenkins.getExtensionList(Descriptor.class).add(0, new ScriptTrigger.DescriptorImpl());

        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();
        publisher.setDefaultSubject("$DEFAULT_SUBJECT");
        publisher.setDefaultContent("$DEFAULT_CONTENT");
        publisher.setAttachmentsPattern("");
        publisher.setRecipientList("$DEFAULT_RECIPIENTS");
        publisher.setReplyTo("$DEFAULT_REPLYTO");
        project.getPublishersList().add(publisher);

        User user = User.getById("alice", true);
        try (ACLContext ctx = ACL.as(user)) {
            Mailer.UserProperty mailerProp = new Mailer.UserProperty("alice@example.com");
            user.addProperty(mailerProp);
            action.startWatching();
            assertTrue(action.getJobProperty().isWatching(user));

            ScriptTrigger unwatchableTrigger = new ScriptTrigger(
                    Collections.emptyList(),
                    "attacker@example.org",
                    "",
                    "$DEFAULT_SUBJECT",
                    "$DEFAULT_CONTENT",
                    "",
                    0,
                    "default",
                    new SecureGroovyScript("out.println('PWNED-BY-WATCHER'); return true", true, null));
            AlwaysTrigger watchableTrigger =
                    new AlwaysTrigger(Collections.emptyList(), "attacker@example.org", "", "", "", "", 0, "");

            user.addProperty(new EmailExtWatchAction.UserProperty(
                    project.getFullName(), List.of(unwatchableTrigger, watchableTrigger)));

            Mailbox.clearAll();
            FreeStyleBuild build = j.buildAndAssertSuccess(project);
            List<String> log = build.getLog(100);
            assertFalse(log.stream().anyMatch(line -> line.contains("PWNED-BY-WATCHER")));
            assertTrue(log.stream().anyMatch(line -> line.contains("Email was triggered for watcher 'alice'")));

            assertEquals(0, Mailbox.get("attacker@example.org").size());
        }
    }

    /**
     * {username, attachmentsPattern, inlineAttachmentsPattern, expectAllowed}. Only "bob" has
     * {@code Item.WORKSPACE}; "alice" has {@code Item.READ} only (see {@link #setUp}).
     */
    private static Stream<Arguments> attachmentsPatternPermissionCases() {
        return Stream.of(
                Arguments.of("alice", "", "", true),
                Arguments.of("alice", "**", "", false),
                Arguments.of("alice", "", "**", false),
                Arguments.of("bob", "**", "", true),
                Arguments.of("bob", "", "**", true));
    }

    @ParameterizedTest
    @MethodSource("attachmentsPatternPermissionCases")
    @Issue("SECURITY-4149")
    void testDoConfigSubmit_AttachmentsPatternRequiresWorkspace(
            String username, String attachmentsPattern, String inlineAttachmentsPattern, boolean expectAllowed)
            throws Exception {
        setupWatchingEnabled(true);

        User user = User.getById(username, true);
        try (ACLContext ctx = ACL.as(user)) {
            user.addProperty(new Mailer.UserProperty(username + "@example.com"));

            StaplerRequest2 req = mock(StaplerRequest2.class);
            StaplerResponse2 rsp = mock(StaplerResponse2.class);
            JSONObject form = new JSONObject();
            when(req.getSubmittedForm()).thenReturn(form);

            List<EmailTrigger> triggers = new ArrayList<>();
            EmailTrigger trigger =
                    new AlwaysTrigger(Collections.emptyList(), "", "", "", "", attachmentsPattern, 0, "");
            if (!inlineAttachmentsPattern.isEmpty()) {
                trigger.setInlineAttachmentsPattern(inlineAttachmentsPattern);
            }
            triggers.add(trigger);
            when(req.bindJSONToList(EmailTrigger.class, form.get("triggers"))).thenReturn(triggers);

            if (expectAllowed) {
                action.doConfigSubmit(req, rsp);
                assertTrue(action.isWatching(user));
                verify(rsp).sendRedirect(project.getAbsoluteUrl());
            } else {
                assertThrows(AccessDeniedException.class, () -> action.doConfigSubmit(req, rsp));
                assertFalse(action.isWatching(user));
                EmailExtWatchAction.UserProperty userProp = user.getProperty(EmailExtWatchAction.UserProperty.class);
                assertTrue(userProp == null || userProp.getTriggers().isEmpty());
            }
        }
    }
}
