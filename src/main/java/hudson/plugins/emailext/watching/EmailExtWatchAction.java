package hudson.plugins.emailext.watching;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.AbstractProject;
import hudson.model.Action;
import hudson.model.Descriptor;
import hudson.model.Item;
import hudson.model.User;
import hudson.model.UserPropertyDescriptor;
import hudson.plugins.emailext.ExtendedEmailPublisher;
import hudson.plugins.emailext.ExtendedEmailPublisherDescriptor;
import hudson.plugins.emailext.plugins.EmailTrigger;
import hudson.tasks.Mailer;
import hudson.tasks.Publisher;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlag;
import net.sf.json.JSONObject;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.export.Exported;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.POST;

/**
 *
 * @author acearl
 */
public class EmailExtWatchAction implements Action {
    /**
     * Per user property that contains
     */
    public static class UserProperty extends hudson.model.UserProperty {
        private List<EmailTrigger> triggers = new ArrayList<>();
        private String projectName;

        public UserProperty(String projectId, List<EmailTrigger> triggers) {
            if (triggers != null) {
                this.triggers = Collections.unmodifiableList(triggers);
            }
            this.projectName = projectId;
        }

        @Exported
        public List<EmailTrigger> getTriggers() {
            return triggers;
        }

        private void clearTriggers() {
            triggers = Collections.emptyList();
        }

        public String getProjectName() {
            return projectName;
        }

        public void setProjectName(String projectName) {
            this.projectName = projectName;
        }

        /**
         * The account-config form has no field for these triggers; they are only ever set through
         * {@link EmailExtWatchAction#doConfigSubmit}. The descriptor's {@code newInstance} always
         * returns {@code null} to block that entry point, so the default reconfiguration (which
         * delegates to it) would otherwise drop this property on every account-settings save.
         */
        @Override
        public UserProperty reconfigure(StaplerRequest2 req, JSONObject form) throws Descriptor.FormException {
            return this;
        }

        @Extension
        public static final class DescriptorImpl extends UserPropertyDescriptor {

            public DescriptorImpl() {
                super(UserProperty.class);
            }

            @NonNull
            @Override
            public String getDisplayName() {
                return "Extended Email Job Watching";
            }

            @Override
            public UserProperty newInstance(User user) {
                return null;
            }

            @Override
            public UserProperty newInstance(StaplerRequest2 req, @NonNull JSONObject json) throws FormException {
                return null;
            }
        }
    }

    private final AbstractProject<?, ?> project;

    public EmailExtWatchAction(AbstractProject<?, ?> project) {
        this.project = project;
    }

    /**
     * On the new job page the action is in the app bar, so it has an icon there when the current user can watch the
     * job. The classic job page links to it from {@code jobMain.groovy} instead.
     */
    @Override
    public String getIconFileName() {
        if (isNewJobPage()
                && User.current() != null
                && Jenkins.get()
                        .getDescriptorByType(ExtendedEmailPublisherDescriptor.class)
                        .isWatchingEnabled()
                && project.hasPermission(Item.READ)) {
            return "/plugin/email-ext/images/add-watch.svg";
        }
        return null;
    }

    private static boolean isNewJobPage() {
        return UserExperimentalFlag.all().stream()
                .filter(flag -> NEW_JOB_PAGE_FLAG.equals(flag.getFlagKey()))
                .findFirst()
                .map(flag -> Boolean.TRUE.equals(flag.getFlagValue()))
                .orElse(false);
    }

    private static final String NEW_JOB_PAGE_FLAG = "new-job-page.flag";

    @Override
    public String getDisplayName() {
        if (isWatching()) {
            return hudson.plugins.emailext.Messages.EmailExtWatchAction_DisplayNameWatching();
        } else {
            return hudson.plugins.emailext.Messages.EmailExtWatchAction_DisplayName();
        }
    }

    @Override
    public String getUrlName() {
        return "emailExtWatch";
    }

    public AbstractProject<?, ?> getProject() {
        return project;
    }

    public boolean isWatching() {
        List<EmailTrigger> triggers = getTriggers();
        return triggers != null && !triggers.isEmpty();
    }

    public List<EmailTrigger> getTriggers() {
        User current = User.current();
        if (current != null) {
            UserProperty p = current.getProperty(UserProperty.class);
            if (p != null && project.getFullName().equalsIgnoreCase(p.getProjectName())) {
                return p.getTriggers();
            }
        }
        return null;
    }

    public EmailExtWatchJobProperty getJobProperty() throws IOException {
        EmailExtWatchJobProperty prop = project.getProperty(EmailExtWatchJobProperty.class);
        if (prop == null) {
            prop = new EmailExtWatchJobProperty();
            project.addProperty(prop);
        }
        return prop;
    }

    public Mailer.UserProperty getMailerProperty() {
        User current = User.current();
        if (current != null) {
            return current.getProperty(Mailer.UserProperty.class);
        }
        return null;
    }

    public ExtendedEmailPublisher getPublisher() {
        for (Publisher pub : project.getPublishersList()) {
            if (pub instanceof ExtendedEmailPublisher publisher) {
                return publisher;
            }
        }
        return null;
    }

    @POST
    public void doStopWatching(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        // See src/main/resources/hudson/plugins/emailext/watching/EmailExtWatchAction/{index,jobMain}.groovy
        User user = User.current();
        if (user != null
                && Jenkins.get()
                        .getDescriptorByType(ExtendedEmailPublisherDescriptor.class)
                        .isWatchingEnabled()) {
            project.checkPermission(Item.READ);

            stopWatching();
            for (hudson.model.UserProperty property : user.getAllProperties()) {
                if (property instanceof EmailExtWatchAction.UserProperty userProperty) {
                    userProperty.clearTriggers();
                    break;
                }
            }
        }
        rsp.sendRedirect(project.getAbsoluteUrl());
    }

    @RequirePOST
    public void doConfigSubmit(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException, ServletException {
        // See src/main/resources/hudson/plugins/emailext/watching/EmailExtWatchAction/{index,jobMain}.groovy
        User user = User.current();
        if (user != null
                && Jenkins.get()
                        .getDescriptorByType(ExtendedEmailPublisherDescriptor.class)
                        .isWatchingEnabled()) {
            project.checkPermission(Item.READ);

            Object json = req.getSubmittedForm().get("triggers");
            List<EmailTrigger> triggers = req.bindJSONToList(EmailTrigger.class, json);

            if (triggers.stream().anyMatch(EmailTrigger::hasAttachmentPattern)) {
                // Attachments are read from the build workspace, so configuring a pattern
                // requires workspace access, not just the ability to view the job.
                project.checkPermission(Item.WORKSPACE);
            }

            Mailer.UserProperty mailerProperty = getMailerProperty();

            if (mailerProperty != null) {
                // override so that the emails only get sent to them.
                List<EmailTrigger> sanitized = sanitizeTriggers(triggers, mailerProperty.getAddress());

                startWatching();
                user.addProperty(new UserProperty(project.getFullName(), sanitized));
            }
        }
        rsp.sendRedirect(project.getAbsoluteUrl());
    }

    /**
     * Drops any trigger whose descriptor is not {@code isWatchable()}; only watchable triggers may be
     * configured by a watcher, whether through the job's watch form or a user's own account config.
     */
    private static List<EmailTrigger> restrictToWatchableTriggers(List<EmailTrigger> triggers) {
        List<EmailTrigger> watchable = new ArrayList<>();
        for (EmailTrigger trigger : triggers) {
            if (trigger.getDescriptor().isWatchable()) {
                watchable.add(trigger);
            }
        }
        return watchable;
    }

    /**
     * Forces every trigger's email to the given address and drops any recipient providers, so a
     * watcher can never configure a trigger to email anyone but themselves.
     */
    private static void restrictRecipients(List<EmailTrigger> triggers, String address) {
        for (EmailTrigger trigger : triggers) {
            trigger.getEmail().setRecipientList(address);
            trigger.getEmail().getRecipientProviders().clear();
        }
    }

    /**
     * Restricts triggers to what a watcher may safely persist or have executed: watchable triggers
     * whose email goes only to the given address, with no recipient providers. Applied both when a
     * watcher saves their triggers and whenever they are executed for a build, so triggers persisted
     * before this restriction existed cannot bypass it.
     */
    public static List<EmailTrigger> sanitizeTriggers(List<EmailTrigger> triggers, String address) {
        List<EmailTrigger> watchable = restrictToWatchableTriggers(triggers);
        restrictRecipients(watchable, address);
        return watchable;
    }

    public void startWatching() throws IOException {
        User user = User.current();
        if (user != null) {
            getJobProperty().addWatcher(user);
            project.save();
        }
    }

    public void stopWatching() throws IOException {
        User user = User.current();
        if (user != null) {
            getJobProperty().removeWatcher(user);
            project.save();
        }
    }

    public boolean isWatching(User user) throws IOException {
        return getJobProperty().isWatching(user);
    }
}
