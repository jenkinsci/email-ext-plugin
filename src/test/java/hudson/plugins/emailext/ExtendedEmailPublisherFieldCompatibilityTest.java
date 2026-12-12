package hudson.plugins.emailext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Other plugins compiled against earlier releases read and write these fields directly, for example
 * view-job-filters ({@code mailer.recipientList}) and configurationslicing. Making them private breaks those
 * plugins at run time with an {@link IllegalAccessError}.
 */
class ExtendedEmailPublisherFieldCompatibilityTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "recipientList",
                "configuredTriggers",
                "contentType",
                "defaultSubject",
                "defaultContent",
                "attachmentsPattern",
                "inlineAttachmentsPattern",
                "attachBuildLog",
                "compressBuildLog",
                "replyTo",
                "from",
                "saveOutput",
                "disabled",
                "throttlingEnabled",
                "matrixTriggerMode"
            })
    void fieldIsStillPublic(String name) throws NoSuchFieldException {
        Field field = ExtendedEmailPublisher.class.getField(name);

        assertTrue(field.isAnnotationPresent(Deprecated.class), name + " should be deprecated");
    }

    @Test
    @SuppressWarnings("deprecation")
    void fieldAndAccessorsShareTheValue() {
        ExtendedEmailPublisher publisher = new ExtendedEmailPublisher();

        publisher.recipientList = "dev@example.com";
        assertEquals("dev@example.com", publisher.getRecipientList());

        publisher.setDefaultSubject("subject");
        assertEquals("subject", publisher.defaultSubject);
    }
}
