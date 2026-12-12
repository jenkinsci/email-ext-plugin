package hudson.plugins.emailext;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.User;
import hudson.plugins.emailext.plugins.trigger.AlwaysTrigger;
import hudson.plugins.emailext.plugins.trigger.SuccessTrigger;
import hudson.plugins.emailext.watching.EmailExtWatchAction;
import hudson.plugins.emailext.watching.EmailExtWatchJobProperty;
import hudson.tasks.Mailer;
import java.io.IOException;
import java.util.Collections;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.jvnet.mock_javamail.Mailbox;

/**
 * Regression test for the WORKSPACE permission bypass via two-job watch.
 *
 * <p>A user watches job A (no attachment pattern → no Workspace permission required), then watches
 * job B with {@code **} (passes because she has Workspace on B). This replaces her stored
 * {@link EmailExtWatchAction.UserProperty} so {@code projectName="own"} but
 * {@code attachmentsPattern="**"}. When job A builds, the publisher must NOT apply her stale
 * triggers — the {@code projectName} must match the building project.
 */
@WithJenkins
class ExtendedEmailPublisherPermissionsTest {

    private static final String ALICE = "alice";
    private static final String ALICE_EMAIL = "alice@example.com";
    private static final String SECRET_FILE = "secret.txt";
    private static final String WATCHER_TRIGGERED_LOG = "Email was triggered for watcher 'alice' for: Always";
    private static final String WATCHER_SKIPPED_LOG_PREFIX =
            "Skipping workspace attachment patterns for watcher 'alice'";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        this.j = rule;
    }

    @AfterEach
    void tearDown() {
        Mailbox.clearAll();
    }

    /**
     * Reproduces the two-job watcher WORKSPACE bypass:
     *
     * <ol>
     *   <li>alice watches "secret" (no attachment pattern) — passes because no Workspace needed.
     *       alice is added to secret's watcher list;
     *       {@code UserProperty = {project="secret", triggers=[Always, attach=""]}} .
     *   <li>alice watches "own" (attachment pattern "**") — passes because alice has Workspace on
     *       "own". UserProperty is replaced: {@code {project="own", triggers=[Always, attach="**"]}}.
     *       alice is also added to own's watcher list; secret's watcher list still contains alice.
     *   <li>"secret" builds — without the fix, the publisher iterates secret's watcher list, finds
     *       alice, reads her {@code UserProperty} (project="own", attach="**") WITHOUT checking
     *       {@code projectName}, and logs "Email was triggered for watcher 'alice'".
     * </ol>
     *
     * <p>Expected (secure): the build log must NOT contain the watcher-triggered line because the
     * publisher re-checks {@code Item.WORKSPACE} on the <em>building</em> project at build time.
     * Alice holds {@code Item.WORKSPACE} on "own" but not on "secret", so her attachment-pattern
     * triggers must be skipped when "secret" builds. Granting workspace only on "own" ensures the
     * test distinguishes a correct permission check (on the building project) from an incorrect
     * project-name equality check (which would also block here, but for the wrong reason).
     */
    @Test
    @Issue("SECURITY-4149")
    void testWatcherWorkspaceBypassViaTwoJobs() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        FreeStyleProject secret = j.createFreeStyleProject("secret");
        FreeStyleProject own = j.createFreeStyleProject("own");

        // alice has Item.WORKSPACE on "own" (where she legitimately configured "**")
        // but NOT on "secret" (which is what builds). The fix must check permission on
        // the building project, not on the project stored in UserProperty.
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ)
                .everywhere()
                .to(ALICE)
                .grant(Item.WORKSPACE)
                .onItems(own)
                .to(ALICE));

        // Both jobs need ExtendedEmailPublisher so _perform() is invoked
        secret.getPublishersList().add(new ExtendedEmailPublisher());
        own.getPublishersList().add(new ExtendedEmailPublisher());

        // "secret" writes a file to its workspace so an attach="**" pattern would find something
        secret.getBuildersList().add(new SecretFileBuilder());

        // Enable watching
        j.jenkins.getDescriptorByType(ExtendedEmailPublisherDescriptor.class).setWatchingEnabled(true);

        User alice = User.getById(ALICE, true);
        alice.addProperty(new Mailer.UserProperty(ALICE_EMAIL));

        // --- Step 1: alice watches "secret" with no attachments ---
        // (No Workspace check needed; alice is added to secret's watcher list)
        EmailExtWatchJobProperty secretWatchProp = new EmailExtWatchJobProperty();
        secret.addProperty(secretWatchProp);
        secretWatchProp.addWatcher(alice);
        secret.save();

        // --- Step 2: alice watches "own" with "**" attachments ---
        // Workspace check would pass because alice has Workspace on "own".
        // This REPLACES alice's UserProperty: projectName="own", triggers=[Always, attach="**"].
        AlwaysTrigger aliceTriggerWithAttach =
                new AlwaysTrigger(Collections.emptyList(), ALICE_EMAIL, "", "", "", "**", 0, "");
        alice.addProperty(
                new EmailExtWatchAction.UserProperty("own", Collections.singletonList(aliceTriggerWithAttach)));

        EmailExtWatchJobProperty ownWatchProp = new EmailExtWatchJobProperty();
        own.addProperty(ownWatchProp);
        ownWatchProp.addWatcher(alice);
        own.save();

        // Build "secret" — alice is still in secret's watcher list, but her UserProperty now
        // references "own" with a "**" attachment pattern.
        FreeStyleBuild build = j.buildAndAssertSuccess(secret);

        // Without the fix: the publisher applies alice's "**" trigger without checking Item.WORKSPACE
        // on "secret", logs WATCHER_TRIGGERED_LOG and would send workspace files to alice.
        // With the fix: Item.WORKSPACE on "secret" is re-checked at build time; alice has none →
        // the watcher is skipped with WATCHER_SKIPPED_LOG_PREFIX and the trigger never fires.
        assertThat(
                "watcher with attachment pattern and no workspace permission must be skipped",
                build.getLog(100),
                not(hasItem(WATCHER_TRIGGERED_LOG)));
        assertThat(
                "build log must record why the watcher was skipped",
                build.getLog(100),
                hasItem(containsString(WATCHER_SKIPPED_LOG_PREFIX)));
    }

    /**
     * Covers the publisher-level attachment pattern path: {@code this.attachmentsPattern} /
     * {@code this.inlineAttachmentsPattern} in {@code createMail()} are applied to every email,
     * including watcher emails, even when the watcher's own trigger carries no pattern. The
     * workspace permission check must fire in that case too.
     *
     * <p>When {@code aliceHasWorkspace=false}: alice's trigger fires but should be skipped because
     * the publisher's attachment pattern requires {@code Item.WORKSPACE} on the building project.
     *
     * <p>When {@code aliceHasWorkspace=true}: alice holds the permission, so the trigger must fire
     * normally.
     */
    @ParameterizedTest(name = "aliceHasWorkspace={0}")
    @ValueSource(booleans = {false, true})
    @Issue("SECURITY-4149")
    void testPublisherAttachmentPatternEnforcedForWatcher(boolean aliceHasWorkspace) throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        FreeStyleProject project = j.createFreeStyleProject("project");

        MockAuthorizationStrategy authz = new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ)
                .everywhere()
                .to(ALICE);
        if (aliceHasWorkspace) {
            authz = authz.grant(Item.WORKSPACE).onItems(project).to(ALICE);
        }
        j.jenkins.setAuthorizationStrategy(authz);

        // Publisher carries a workspace attachment pattern; the watcher trigger does NOT.
        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();
        publisher.setAttachmentsPattern(SECRET_FILE);
        project.getPublishersList().add(publisher);
        project.getBuildersList().add(new SecretFileBuilder());

        j.jenkins.getDescriptorByType(ExtendedEmailPublisherDescriptor.class).setWatchingEnabled(true);

        User alice = User.getById(ALICE, true);
        alice.addProperty(new Mailer.UserProperty(ALICE_EMAIL));

        // Alice watches with a trigger that has no attachment pattern of its own.
        AlwaysTrigger triggerNoAttach = new AlwaysTrigger(Collections.emptyList(), ALICE_EMAIL, "", "", "", "", 0, "");
        alice.addProperty(new EmailExtWatchAction.UserProperty("project", Collections.singletonList(triggerNoAttach)));

        EmailExtWatchJobProperty watchProp = new EmailExtWatchJobProperty();
        project.addProperty(watchProp);
        watchProp.addWatcher(alice);
        project.save();

        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        java.util.List<String> log = build.getLog(100);

        if (aliceHasWorkspace) {
            assertThat(
                    "watcher with workspace permission must fire even with publisher-level attachment pattern",
                    log,
                    hasItem(WATCHER_TRIGGERED_LOG));
            assertThat(log, not(hasItem(containsString(WATCHER_SKIPPED_LOG_PREFIX))));
        } else {
            assertThat(
                    "watcher without workspace permission must be skipped when publisher sets attachment pattern",
                    log,
                    not(hasItem(WATCHER_TRIGGERED_LOG)));
            assertThat(log, hasItem(containsString(WATCHER_SKIPPED_LOG_PREFIX)));
        }
    }

    /**
     * Verifies that when a watcher holds a mix of triggers — one attachment-free and one with {@code
     * **} — and lacks {@code Item.WORKSPACE}, only the attachment-bearing trigger is suppressed; the
     * attachment-free trigger still fires.
     *
     * <p>This guards against over-blocking: skipping the entire watcher because one trigger carries a
     * pattern would silently drop unrelated notifications.
     */
    @Test
    @Issue("SECURITY-4149")
    void testMixedTriggersOnlyAttachmentBearingOnesAreFiltered() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        FreeStyleProject project = j.createFreeStyleProject("project");

        // alice has READ only — no WORKSPACE
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ)
                .everywhere()
                .to(ALICE));

        project.getPublishersList().add(new ExtendedEmailPublisher());
        project.getBuildersList().add(new SecretFileBuilder());

        j.jenkins.getDescriptorByType(ExtendedEmailPublisherDescriptor.class).setWatchingEnabled(true);

        User alice = User.getById(ALICE, true);
        alice.addProperty(new Mailer.UserProperty(ALICE_EMAIL));

        // Watcher has two triggers: Success (no pattern) + Always (with **)
        SuccessTrigger successTrigger = new SuccessTrigger(Collections.emptyList(), ALICE_EMAIL, "", "", "", "", 0, "");
        AlwaysTrigger alwaysTriggerWithAttach =
                new AlwaysTrigger(Collections.emptyList(), ALICE_EMAIL, "", "", "", "**", 0, "");
        alice.addProperty(new EmailExtWatchAction.UserProperty(
                "project", java.util.List.of(successTrigger, alwaysTriggerWithAttach)));

        EmailExtWatchJobProperty watchProp = new EmailExtWatchJobProperty();
        project.addProperty(watchProp);
        watchProp.addWatcher(alice);
        project.save();

        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        java.util.List<String> log = build.getLog(100);

        assertThat(
                "attachment-free Success trigger must still fire",
                log,
                hasItem("Email was triggered for watcher 'alice' for: " + SuccessTrigger.TRIGGER_NAME));
        assertThat(
                "attachment-bearing Always trigger must be suppressed",
                log,
                not(hasItem("Email was triggered for watcher 'alice' for: " + AlwaysTrigger.TRIGGER_NAME)));
        assertThat("skip message must appear", log, hasItem(containsString(WATCHER_SKIPPED_LOG_PREFIX)));
    }

    /** Named inner class to avoid anonymous-class serialization warnings. */
    private static final class SecretFileBuilder extends TestBuilder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException, IOException {
            build.getWorkspace().child(SECRET_FILE).write("confidential-data", "UTF-8");
            return true;
        }
    }
}
