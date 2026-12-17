package hudson.plugins.emailext.watching;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import hudson.model.FreeStyleProject;
import hudson.model.User;
import hudson.plugins.emailext.ExtendedEmailPublisher;
import hudson.plugins.emailext.ExtendedEmailPublisherDescriptor;
import hudson.security.ACL;
import hudson.security.ACLContext;
import jenkins.model.experimentalflags.UserExperimentalFlag;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Where the watch link is on the classic and the new job page.
 */
@WithJenkins
class EmailExtWatchActionPageTest {

    private static final String NEW_JOB_PAGE = "new-job-page.flag.defaultValue";

    private JenkinsRule j;
    private FreeStyleProject project;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.getDescriptorByType(ExtendedEmailPublisherDescriptor.class).setWatchingEnabled(true);
        project = j.createFreeStyleProject("watched");
        project.getPublishersList().add(new ExtendedEmailPublisher());
        User.getById("alice", true);
    }

    @AfterEach
    void clearFlag() {
        System.clearProperty(NEW_JOB_PAGE);
    }

    @Test
    void newJobPageHasWatchInTheAppBar() throws Exception {
        assumeTrue(
                UserExperimentalFlag.all().stream().anyMatch(flag -> "new-job-page.flag".equals(flag.getFlagKey())),
                "this core has no new job page");
        System.setProperty(NEW_JOB_PAGE, "true");

        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertThat(project.getAction(EmailExtWatchAction.class).getIconFileName(), notNullValue());
        }

        HtmlPage page = goTo();
        // the app bar lists its actions as JSON in a template
        assertThat(page.getWebResponse().getContentAsString(), containsString("emailExtWatch"));
        for (DomNode card : page.querySelectorAll(".jenkins-card")) {
            assertThat(card.getTextContent(), not(containsString("Watch Job")));
        }
        assertThat(page.querySelectorAll("a[href$='emailExtWatch']").size(), is(0));
    }

    @Test
    void classicJobPageLinksToWatchFromTheMainPanel() throws Exception {
        HtmlPage page = goTo();

        assertThat(
                page.querySelectorAll("a[href$='emailExtWatch']").stream()
                        .map(DomNode::getTextContent)
                        .map(String::strip)
                        .toList(),
                hasItem("Watch Job"));
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertNull(project.getAction(EmailExtWatchAction.class).getIconFileName());
        }
    }

    private HtmlPage goTo() throws Exception {
        JenkinsRule.WebClient wc =
                j.createWebClient().withJavaScriptEnabled(false).login("alice");
        return wc.goTo(project.getUrl());
    }
}
