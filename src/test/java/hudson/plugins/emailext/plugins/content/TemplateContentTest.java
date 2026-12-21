package hudson.plugins.emailext.plugins.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.plugins.emailext.ExtendedEmailPublisher;
import hudson.plugins.emailext.ExtendedEmailPublisherContext;
import hudson.plugins.emailext.plugins.ContentBuilder;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.custom.CustomConfig;
import org.jenkinsci.plugins.configfiles.custom.CustomConfig.CustomConfigProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class TemplateContentTest {

    private static JenkinsRule j;
    private TemplateContent content;
    private TaskListener listener;

    @BeforeAll
    static void beforeClass(JenkinsRule rule) {
        j = rule;
    }

    @BeforeEach
    void setUp() {
        content = new TemplateContent();
        listener = StreamTaskListener.fromStdout();
    }

    @Test
    void testMacroMetadata() {
        assertTrue(content.acceptsMacroName(TemplateContent.MACRO_NAME));
        assertFalse(content.acceptsMacroName("SCRIPT"));
        assertTrue(content.hasNestedContent());
        assertEquals(CustomConfigProvider.class, content.getProviderClass());
    }

    @Test
    void testEmptyAndNullFileReturnEmptyString() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("empty-template");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        content.file = "";
        assertEquals("", content.evaluate(build, listener, TemplateContent.MACRO_NAME));

        content.file = null;
        assertEquals("", content.evaluate(build, listener, TemplateContent.MACRO_NAME));
    }

    @Test
    void testWhenTemplateNotFoundReturnsMissingFileMessage() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("missing-template");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        content.file = "template-does-not-exist";
        String output = content.evaluate(build, listener, TemplateContent.MACRO_NAME);

        assertEquals(
                "Plain Text file [template-does-not-exist] was not found in the workspace, $JENKINS_HOME/email-templates, or in the plugin resources.",
                output);
    }

    @Test
    void testLoadsTemplateFromEmailTemplatesFolderWithDefaultExtension() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("disk-template");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        File scriptsDir = AbstractEvalContent.scriptsFolder();
        assertTrue(scriptsDir.exists() || scriptsDir.mkdirs());
        File templateFile = new File(scriptsDir, "plain-sample.txt");
        Files.writeString(templateFile.toPath(), "Hello from email-templates!", StandardCharsets.UTF_8);

        try {
            content.file = "plain-sample";
            assertEquals("Hello from email-templates!", content.evaluate(build, listener, TemplateContent.MACRO_NAME));

            content.file = "plain-sample.txt";
            assertEquals("Hello from email-templates!", content.evaluate(build, listener, TemplateContent.MACRO_NAME));
        } finally {
            assertTrue(
                    Files.deleteIfExists(templateFile.toPath()), "Template file stream should be closed after reading");
        }
    }

    @Test
    void testLoadsTemplateFromWorkspaceAndExpandsNestedTokens() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("workspace-template");
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener buildListener)
                    throws InterruptedException, IOException {
                FilePath workspace = build.getWorkspace();
                assertNotNull(workspace);
                FilePath file = workspace.child("templates").child("notice.txt");
                FilePath parent = file.getParent();
                assertNotNull(parent);
                parent.mkdirs();
                file.write("Build #$BUILD_NUMBER completed", StandardCharsets.UTF_8.name());
                return true;
            }
        });
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        content.file = "templates/notice";
        assertEquals("Build #$BUILD_NUMBER completed", content.evaluate(build, listener, TemplateContent.MACRO_NAME));

        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();
        ExtendedEmailPublisherContext context = new ExtendedEmailPublisherContext(
                publisher, build, build.getWorkspace(), j.createLocalLauncher(), listener);
        String expanded = ContentBuilder.transformText(
                "${TEMPLATE, file=\"templates/notice.txt\"}", context, Collections.emptyList());
        assertEquals("Build #1 completed", expanded);
    }

    @Test
    void testRejectsPathOutsideScriptsFolder(@TempDir Path tempDir) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("traversal-template");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        Path outsideFile = tempDir.resolve("secret.txt");
        Files.writeString(outsideFile, "do-not-leak", StandardCharsets.UTF_8);

        content.file = outsideFile.toAbsolutePath().toString();
        String output = content.evaluate(build, listener, TemplateContent.MACRO_NAME);
        assertTrue(output.startsWith("Plain Text file ["));

        content.file = "../secret.txt";
        String relativeOutput = content.evaluate(build, listener, TemplateContent.MACRO_NAME);
        assertEquals(
                "Plain Text file [../secret.txt] was not found in the workspace, $JENKINS_HOME/email-templates, or in the plugin resources.",
                relativeOutput);
    }

    @Test
    void testLoadsManagedTemplate() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("managed-template");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        String configId = "managed-plain-" + UUID.randomUUID();
        String configName = "managed-plain-template";
        GlobalConfigFiles.get().save(new CustomConfig(configId, configName, "", "Managed text body"));
        try {
            content.file = "managed:" + configName;
            assertEquals("Managed text body", content.evaluate(build, listener, TemplateContent.MACRO_NAME));

            content.file = "managed:missing-custom-template";
            assertEquals(
                    "Plain Text file [managed:missing-custom-template] was not found in the workspace, $JENKINS_HOME/email-templates, or in the plugin resources.",
                    content.evaluate(build, listener, TemplateContent.MACRO_NAME));
        } finally {
            GlobalConfigFiles.get().remove(configId);
        }
    }

    @Test
    void testClosesInputStreamOnSuccessAndReadFailure() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("stream-close");
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        AtomicBoolean closedOnSuccess = new AtomicBoolean(false);
        TemplateContent successContent = new TemplateContent() {
            @Override
            protected InputStream getFileInputStream(
                    Run<?, ?> run, FilePath workspace, String fileName, String extension) {
                return new ByteArrayInputStream("stream-body".getBytes(StandardCharsets.UTF_8)) {
                    @Override
                    public void close() throws IOException {
                        closedOnSuccess.set(true);
                        super.close();
                    }
                };
            }
        };
        successContent.file = "sample.txt";
        assertEquals("stream-body", successContent.evaluate(build, listener, TemplateContent.MACRO_NAME));
        assertTrue(closedOnSuccess.get(), "InputStream should be closed after successful evaluation");

        AtomicBoolean closedOnError = new AtomicBoolean(false);
        TemplateContent failingContent = new TemplateContent() {
            @Override
            protected InputStream getFileInputStream(
                    Run<?, ?> run, FilePath workspace, String fileName, String extension) {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("simulated read error");
                    }

                    @Override
                    public void close() {
                        closedOnError.set(true);
                    }
                };
            }
        };
        failingContent.file = "failing.txt";
        assertThrows(IOException.class, () -> failingContent.evaluate(build, listener, TemplateContent.MACRO_NAME));
        assertTrue(closedOnError.get(), "InputStream should be closed even when reading throws an IOException");
    }
}
