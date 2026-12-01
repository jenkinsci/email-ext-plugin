package hudson.plugins.emailext.recipients;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.EnvVars;
import hudson.model.TaskListener;
import hudson.model.User;
import hudson.plugins.emailext.EmailRecipientUtils;
import hudson.plugins.emailext.ExtendedEmailPublisher;
import hudson.tasks.Mailer;
import hudson.util.FormValidation;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.LinkedHashSet;
import java.util.Set;
import org.apache.commons.collections.CollectionUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class EmailRecipientUtilsTest {

    private EmailRecipientUtils emailRecipientUtils;
    private EnvVars envVars;

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) {
        this.j = j;
        emailRecipientUtils = new EmailRecipientUtils();
        envVars = new EnvVars();
    }

    @Test
    @Issue("JENKINS-32889")
    void testDelimiters() throws Exception {
        String[] testStrings = {
            "mickey@disney.com;donald@disney.com;goofy@disney.com;pluto@disney.com",
            "mickey@disney.com donald@disney.com goofy@disney.com pluto@disney.com",
            "mickey@disney.com,donald@disney.com,goofy@disney.com,pluto@disney.com"
        };
        for (String testString : testStrings) {
            Set<InternetAddress> addresses =
                    EmailRecipientUtils.convertRecipientString(testString, envVars, EmailRecipientUtils.TO);

            assertEquals(
                    setOf("mickey@disney.com", "donald@disney.com", "goofy@disney.com", "pluto@disney.com"), addresses);
        }
    }

    @Test
    void testConvertRecipientList_emptyRecipientStringShouldResultInEmptyEmailList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("", envVars);

        assertThat(internetAddresses, is(empty()));
    }

    @Test
    void testConvertRecipientList_emptyRecipientStringWithWhitespaceShouldResultInEmptyEmailList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("   ", envVars);

        assertThat(internetAddresses, is(empty()));
    }

    @Test
    void testConvertRecipientList_singleRecipientShouldResultInOneEmailAddressInList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses =
                EmailRecipientUtils.convertRecipientString("ashlux@gmail.com", envVars);

        assertEquals(setOf("ashlux@gmail.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_singleRecipientWithWhitespaceShouldResultInOneEmailAddressInList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses =
                EmailRecipientUtils.convertRecipientString(" ashlux@gmail.com ", envVars);

        assertEquals(setOf("ashlux@gmail.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_commaSeparatedRecipientStringShouldResultInMultipleEmailAddressesInList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses =
                EmailRecipientUtils.convertRecipientString("ashlux@gmail.com, mickeymouse@disney.com", envVars);

        assertEquals(setOf("ashlux@gmail.com", "mickeymouse@disney.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_spaceSeparatedRecipientStringShouldResultInMultipleEmailAddressesInList()
            throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses =
                EmailRecipientUtils.convertRecipientString("ashlux@gmail.com mickeymouse@disney.com", envVars);

        assertEquals(setOf("ashlux@gmail.com", "mickeymouse@disney.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_emailAddressesShouldBeUnique() throws AddressException, UnsupportedEncodingException {
        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString(
                "ashlux@gmail.com, mickeymouse@disney.com, ashlux@gmail.com", envVars);

        assertEquals(setOf("ashlux@gmail.com", "mickeymouse@disney.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_recipientStringShouldBeExpanded()
            throws AddressException, UnsupportedEncodingException {
        envVars.put("EMAIL_LIST", "ashlux@gmail.com");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);

        assertEquals(setOf("ashlux@gmail.com"), internetAddresses);
    }

    @Test
    void testValidateFormRecipientList_validationShouldPassAListOfGoodEmailAddresses() {
        FormValidation formValidation =
                emailRecipientUtils.validateFormRecipientList("ashlux@gmail.com internal somewhere@domain");

        assertEquals(FormValidation.Kind.OK, formValidation.kind);
    }

    @Test
    void testValidateFormRecipientList_validationShouldFailWithBadEmailAddress() {
        FormValidation formValidation = emailRecipientUtils.validateFormRecipientList("@@@");

        assertEquals(FormValidation.Kind.ERROR, formValidation.kind);
    }

    @Test
    void testConvertRecipientList_defaultSuffix() throws AddressException, UnsupportedEncodingException {
        ExtendedEmailPublisher.descriptor().setDefaultSuffix("@gmail.com");
        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("ashlux", envVars);

        assertEquals(setOf("ashlux@gmail.com"), internetAddresses);
    }

    @Test
    void testConvertRecipientList_userName() throws AddressException, IOException {
        ExtendedEmailPublisher.descriptor().setDefaultSuffix("@gmail.com");
        User u = User.getById("advantiss", true);
        u.setFullName("Peter Samoshkin");
        Mailer.UserProperty prop = new Mailer.UserProperty("advantiss@xxx.com");
        u.addProperty(prop);

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("advantiss", envVars);

        assertEquals(setOf("advantiss@xxx.com"), internetAddresses);
    }

    @Test
    void testCC() throws Exception {
        envVars.put("EMAIL_LIST", "ashlux@gmail.com, cc:slide.o.mix@gmail.com, another@gmail.com");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);

        assertEquals(setOf("ashlux@gmail.com", "another@gmail.com"), internetAddresses);

        internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars, EmailRecipientUtils.CC);

        assertEquals(setOf("slide.o.mix@gmail.com"), internetAddresses);
    }

    @Test
    void testBCC() throws Exception {
        envVars.put("EMAIL_LIST", "ashlux@gmail.com, bcc:slide.o.mix@gmail.com, another@gmail.com");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);

        assertEquals(setOf("ashlux@gmail.com", "another@gmail.com"), internetAddresses);

        internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars, EmailRecipientUtils.BCC);

        assertEquals(setOf("slide.o.mix@gmail.com"), internetAddresses);
    }

    @Test
    void testBCCandCC() throws Exception {
        envVars.put(
                "EMAIL_LIST", "ashlux@gmail.com, bcc:slide.o.mix@gmail.com, another@gmail.com, cc:example@gmail.com");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);

        assertEquals(setOf("ashlux@gmail.com", "another@gmail.com"), internetAddresses);

        internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars, EmailRecipientUtils.BCC);

        assertEquals(setOf("slide.o.mix@gmail.com"), internetAddresses);

        internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars, EmailRecipientUtils.CC);

        assertEquals(setOf("example@gmail.com"), internetAddresses);
    }

    @Test
    void testSameRecipientInTOandCCandBCC_ShouldNotBeFilteredFromTOandCC() throws Exception {
        String recipientListString = "user@gmail.com, bcc:user@gmail.com, cc:user@gmail.com";

        Set<InternetAddress> toInternetAddresses =
                EmailRecipientUtils.convertRecipientString(recipientListString, envVars);

        assertEquals(setOf("user@gmail.com"), toInternetAddresses);

        Set<InternetAddress> ccInternetAddresses =
                EmailRecipientUtils.convertRecipientString(recipientListString, envVars, EmailRecipientUtils.CC);

        assertEquals(setOf("user@gmail.com"), ccInternetAddresses);

        Set<InternetAddress> bccInternetAddresses =
                EmailRecipientUtils.convertRecipientString(recipientListString, envVars, EmailRecipientUtils.BCC);

        assertEquals(setOf("user@gmail.com"), bccInternetAddresses);
    }

    @Test
    void testUTF8() throws Exception {
        envVars.put("EMAIL_LIST", "ashlux@gmail.com, cc:slide.o.mix@gmail.com, 愛嬋 <another@gmail.com>");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);

        assertEquals(setOf("ashlux@gmail.com", "another@gmail.com"), internetAddresses);
        assertEquals("愛嬋", ((InternetAddress) CollectionUtils.get(internetAddresses, 1)).getPersonal());

        internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars, EmailRecipientUtils.CC);

        assertEquals(setOf("slide.o.mix@gmail.com"), internetAddresses);
    }

    @Test
    void testBackwardsNames() throws Exception {
        envVars.put("EMAIL_LIST", "\"Mouse, Mickey\" <mickey@disney.com>, minnie@disney.com");

        Set<InternetAddress> internetAddresses = EmailRecipientUtils.convertRecipientString("$EMAIL_LIST", envVars);
        assertEquals(setOf("mickey@disney.com", "minnie@disney.com"), internetAddresses);
        assertEquals("Mouse, Mickey", ((InternetAddress) CollectionUtils.get(internetAddresses, 0)).getPersonal());
    }

    /**
     * SECURITY: CRLF header-injection via poisoned user email (user-profile path).
     *
     * Attack: user sets Jenkins profile email to "attacker@evil.com\r\nBcc: secret@attacker.tld".
     * A recipient list that contains only the username (no @) triggers the lookup path which calls
     * address.setAddress(userEmail) — a plain field write with no CRLF check.
     *
     * Reproduction in Jenkins UI:
     *  1. Log in as any user with Overall/Read.
     *  2. Go to <jenkins>/user/<username>/configure.
     *  3. Set Email Address to: attacker@evil.com\r\nBcc: secret@attacker.tld
     *     (paste the literal CR+LF bytes, or use a script-console to set the property).
     *  4. Configure a job to use Email Extension with "$DEFAULT_RECIPIENTS" or the Developers
     *     recipient provider, so the username appears as a bare token.
     *  5. Trigger a build — the outgoing SMTP DATA would contain an injected Bcc header.
     *
     * Expected after fix: AddressException is thrown before the poisoned value reaches the wire.
     */
    @Test
    @Issue("SECURITY-3818")
    public void testCRLFInjectionViaUserEmailIsRejected() throws Exception {
        String[][] cases = {
            // description, poisoned address stored in Mailer.UserProperty
            {"bare CRLF Bcc injection", "attacker@evil.com\r\nBcc: secret@attacker.tld"},
            {"bare CRLF To injection", "attacker@evil.com\r\nTo: second@victim.tld"},
            {"LF-only injection", "attacker@evil.com\nBcc: secret@attacker.tld"},
            {"CR-only injection", "attacker@evil.com\rBcc: secret@attacker.tld"},
            // No @ in userEmail: rejectControlCharacters() must catch this before validate() is skipped
            {"CRLF without @ (no suffix path)", "attackernoat\r\nBcc: secret@attacker.tld"},
            {"LF-only without @", "evil\nattacker"},
        };

        for (int i = 0; i < cases.length; i++) {
            String description = cases[i][0];
            String poisonedEmail = cases[i][1];

            // Use a unique user per case so each property assignment is independent.
            User u = User.getById("crlf_victim_" + i, true);
            Mailer.UserProperty prop = new Mailer.UserProperty(poisonedEmail);
            u.addProperty(prop);

            try {
                EmailRecipientUtils.convertRecipientString(u.getId(), envVars);
                org.junit.Assert.fail("Expected AddressException for case: " + description);
            } catch (AddressException expected) {
                // expected: validate() on the raw stored value must reject the CRLF payload
            }
        }
    }

    /**
     * SECURITY: CRLF header-injection via poisoned defaultSuffix appended to a bare username.
     *
     * Attack: admin configures defaultSuffix to "\r\nBcc: secret@attacker.tld" (or an attacker
     * with Jenkins/Administer sets it). A bare-username recipient has the suffix appended via
     * address.setAddress(username + defaultSuffix) without validation.
     *
     * Expected after fix: AddressException is thrown.
     */
    @Test
    @Issue("SECURITY-3818")
    public void testCRLFInjectionViaDefaultSuffixIsRejected() throws Exception {
        String[][] cases = {
            {"suffix with CRLF Bcc", "@corp.com\r\nBcc: secret@attacker.tld"},
            {"suffix with LF only", "@corp.com\nBcc: secret@attacker.tld"},
        };

        for (String[] tc : cases) {
            String description = tc[0];
            String poisonedSuffix = tc[1];

            ExtendedEmailPublisher.descriptor().setDefaultSuffix(poisonedSuffix);
            try {
                EmailRecipientUtils.convertRecipientString("someuser", envVars);
                org.junit.Assert.fail("Expected AddressException for case: " + description);
            } catch (AddressException expected) {
                // expected
            } finally {
                ExtendedEmailPublisher.descriptor().setDefaultSuffix(null);
            }
        }
    }

    /** Regression guard: legitimate username → resolved email must still work. */
    @Test
    public void testLegitimateUserEmailResolutionUnaffectedByFix() throws Exception {
        User u = User.getById("legit_user", true);
        Mailer.UserProperty prop = new Mailer.UserProperty("legit@corp.com");
        u.addProperty(prop);

        Set<InternetAddress> result = EmailRecipientUtils.convertRecipientString("legit_user", envVars);
        assertEquals(setOf("legit@corp.com"), result);
    }

    /** Regression guard: defaultSuffix appended to bare username must still work. */
    @Test
    public void testLegitimateDefaultSuffixResolutionUnaffectedByFix() throws Exception {
        ExtendedEmailPublisher.descriptor().setDefaultSuffix("@corp.com");
        try {
            Set<InternetAddress> result = EmailRecipientUtils.convertRecipientString("someuser", envVars);
            assertEquals(setOf("someuser@corp.com"), result);
        } finally {
            ExtendedEmailPublisher.descriptor().setDefaultSuffix(null);
        }
    }

    /**
     * Regression guard: local-part-only profile email + defaultSuffix must resolve correctly.
     * Earlier versions of the fix called validate() before suffix expansion, breaking this path.
     */
    @Test
    @Issue("SECURITY-3818")
    public void testLocalPartOnlyProfileEmailCompletedByDefaultSuffix() throws Exception {
        ExtendedEmailPublisher.descriptor().setDefaultSuffix("@corp.com");
        try {
            User u = User.getById("localpart_user", true);
            u.addProperty(new Mailer.UserProperty("localpart_user"));

            Set<InternetAddress> result = EmailRecipientUtils.convertRecipientString("localpart_user", envVars);
            assertEquals(setOf("localpart_user@corp.com"), result);
        } finally {
            ExtendedEmailPublisher.descriptor().setDefaultSuffix(null);
        }
    }

    /**
     * SECURITY: CRLF in a local-part-only profile email must still be caught via the
     * defaultSuffix expansion path (line-106 validate), not the early validate at line 95.
     */
    @Test
    @Issue("SECURITY-3818")
    public void testCRLFInLocalPartOnlyProfileEmailRejectedViaSuffixPath() throws Exception {
        ExtendedEmailPublisher.descriptor().setDefaultSuffix("@corp.com");
        try {
            User u = User.getById("crlf_localpart", true);
            u.addProperty(new Mailer.UserProperty("evil\r\nBcc: secret"));

            try {
                EmailRecipientUtils.convertRecipientString("crlf_localpart", envVars);
                org.junit.Assert.fail("Expected AddressException");
            } catch (AddressException expected) {
                // validate() after suffix expansion catches the control character
            }
        } finally {
            ExtendedEmailPublisher.descriptor().setDefaultSuffix(null);
        }
    }

    @Test
    void testIsAllowedDomain_bareDomainMatchesDomainAndSubdomains() {
        // "domain" (no leading @) -> the domain itself or any subdomain should be allowed
        ExtendedEmailPublisher.descriptor().setAllowedDomains("disney.com");

        assertTrue(
                EmailRecipientUtils.isAllowedDomain("mickey@disney.com", TaskListener.NULL),
                "mickey@disney.com is on the allowed domain and should be allowed");
        assertTrue(
                EmailRecipientUtils.isAllowedDomain("minnie@sub.disney.com", TaskListener.NULL),
                "a subdomain of the allowed domain should be allowed");
        assertTrue(
                EmailRecipientUtils.isAllowedDomain("goofy@sub.sub.disney.com", TaskListener.NULL),
                "a nested subdomain of the allowed domain should be allowed");

        assertFalse(
                EmailRecipientUtils.isAllowedDomain("mickey@attackerdisney.com", TaskListener.NULL),
                "attackerdisney.com is not disney.com and must not be allowed");
        assertFalse(
                EmailRecipientUtils.isAllowedDomain("donald@foo.com", TaskListener.NULL),
                "an unrelated domain must not be allowed");
    }

    @Test
    void testIsAllowedDomain_atPrefixMatchesExactDomainOnly() {
        // "@domain" -> exact domain only, no subdomains
        ExtendedEmailPublisher.descriptor().setAllowedDomains("@disney.com");

        assertTrue(
                EmailRecipientUtils.isAllowedDomain("mickey@disney.com", TaskListener.NULL),
                "mickey@disney.com matches the exact allowed domain and should be allowed");

        assertFalse(
                EmailRecipientUtils.isAllowedDomain("minnie@sub.disney.com", TaskListener.NULL),
                "subdomains must not be allowed when the domain is specified with a leading @");
        assertFalse(
                EmailRecipientUtils.isAllowedDomain("mickey@attackerdisney.com", TaskListener.NULL),
                "attackerdisney.com is not disney.com and must not be allowed");
    }

    // Test helper:

    private static Set<InternetAddress> setOf(String... emailAddresses) throws AddressException {
        final Set<InternetAddress> addresses = new LinkedHashSet<>();
        for (String emailAddress : emailAddresses) {
            addresses.add(new InternetAddress(emailAddress));
        }
        return addresses;
    }
}
