package hudson.plugins.emailext.watching.EmailExtWatchAction
// Namespaces
def t = namespace("/lib/hudson")

import hudson.model.User

// The new job page has the action in the app bar, see EmailExtWatchAction#getIconFileName
if(app.getDescriptor('hudson.plugins.emailext.ExtendedEmailPublisher').watchingEnabled && User.current() != null && my.iconFileName == null) {
    table(style: "margin-top: 1em; margin-left:1em;") {
        t.summary(icon: "/plugin/email-ext/images/add-watch.svg", href: my.urlName, permission: my.project.READ, my.displayName)
    }
}
