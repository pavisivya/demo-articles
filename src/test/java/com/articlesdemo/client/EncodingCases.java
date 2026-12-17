package com.articlesdemo.client;

import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;

/** Username inputs and how they must look on the wire (ImplementationPlan: encoding test cases). */
final class EncodingCases {

    private EncodingCases() {
    }

    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of("epaga", "epaga"),
                Arguments.of("john doe", "john%20doe"),
                Arguments.of("a+b", "a%2Bb"),
                Arguments.of("x&page=99", "x%26page%3D99"),
                Arguments.of("50%", "50%25"),
                Arguments.of("a#b", "a%23b"),
                Arguments.of("José", "Jos%C3%A9"));
    }
}
