package io.framework.event.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EventConsumerRefTest {

    @Test
    void classifiesKnownSchemes() {
        assertThat(EventConsumerRef.schemeOf("noop:anything"))
                .isEqualTo(EventConsumerRef.Scheme.NOOP);
        assertThat(EventConsumerRef.schemeOf("log:sink-a")).isEqualTo(EventConsumerRef.Scheme.LOG);
        assertThat(EventConsumerRef.schemeOf("gate:messaging.message.send"))
                .isEqualTo(EventConsumerRef.Scheme.GATE);
        assertThat(EventConsumerRef.schemeOf("opaque:a")).isEqualTo(EventConsumerRef.Scheme.OPAQUE);
        assertThat(EventConsumerRef.schemeOf("plain-ref"))
                .isEqualTo(EventConsumerRef.Scheme.OPAQUE);
    }

    @Test
    void remainderSkipsSchemePrefix() {
        assertThat(EventConsumerRef.remainder("log:sink-a")).isEqualTo("sink-a");
        assertThat(EventConsumerRef.remainder("plain-ref")).isEqualTo("plain-ref");
    }
}
