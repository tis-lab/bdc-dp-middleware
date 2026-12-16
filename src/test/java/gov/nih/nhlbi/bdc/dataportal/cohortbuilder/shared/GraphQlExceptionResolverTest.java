package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared;

import graphql.GraphQLError;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.MergedField;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a client sees when a resolver fails: a stable code and a message that is safe to show. Anything
 * that is not a deliberate API error must come out generic, so no internal detail leaves the service.
 */
class GraphQlExceptionResolverTest {
    private final GraphQlExceptionResolver resolver = new GraphQlExceptionResolver();

    private static DataFetchingEnvironment environmentFor(String field) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .mergedField(MergedField.newMergedField(Field.newField(field).build()).build())
                .executionStepInfo(ExecutionStepInfo.newExecutionStepInfo()
                        .type(Scalars.GraphQLString).path(ResultPath.rootPath().segment(field)).build())
                .build();
    }

    private GraphQLError resolve(Throwable failure) {
        return resolver.resolveToSingleError(failure, environmentFor("search"));
    }

    static Stream<Arguments> deliberateApiErrors() {
        return Stream.of(
                Arguments.of(ApiException.Code.BAD_USER_INPUT, ErrorType.BAD_REQUEST),
                Arguments.of(ApiException.Code.UPSTREAM_TIMEOUT, ErrorType.INTERNAL_ERROR),
                Arguments.of(ApiException.Code.UPSTREAM_UNAVAILABLE, ErrorType.INTERNAL_ERROR),
                Arguments.of(ApiException.Code.UPSTREAM_INVALID_RESPONSE, ErrorType.INTERNAL_ERROR));
    }

    @ParameterizedTest(name = "{0} is reported as {1}")
    @MethodSource("deliberateApiErrors")
    void anApiErrorKeepsItsStableCodeAndMessage(ApiException.Code code, ErrorType type) {
        var error = resolve(new ApiException(code, "a message written for the client"));

        assertThat(error.getMessage()).isEqualTo("a message written for the client");
        assertThat(error.getErrorType()).isEqualTo(type);
        assertThat(error.getExtensions()).containsEntry("code", code.name());
    }

    @Test
    void theErrorPointsAtTheFieldThatFailed() {
        var error = resolver.resolveToSingleError(new ApiException(ApiException.Code.BAD_USER_INPUT, "bad"), environmentFor("summary"));

        assertThat(error.getPath()).containsExactly("summary");
    }

    @Test
    void aMissingRecordIsNotFoundWithoutTheOriginalReason() {
        var error = resolve(new ResponseStatusException(HttpStatus.NOT_FOUND, "row 42 of hm.participant is missing"));

        assertThat(error.getErrorType()).isEqualTo(ErrorType.NOT_FOUND);
        assertThat(error.getExtensions()).containsEntry("code", "NOT_FOUND");
        assertThat(error.getMessage()).isEqualTo("Requested synthetic record was not found.").doesNotContain("hm.participant");
    }

    @Test
    void aBadRequestStatusIsBadUserInputWithAGenericMessage() {
        var error = resolve(new ResponseStatusException(HttpStatus.BAD_REQUEST, "column ssn is not allowed"));

        assertThat(error.getErrorType()).isEqualTo(ErrorType.BAD_REQUEST);
        assertThat(error.getExtensions()).containsEntry("code", "BAD_USER_INPUT");
        assertThat(error.getMessage()).isEqualTo("Invalid synthetic query arguments.").doesNotContain("ssn");
    }

    @Test
    void anyOtherStatusIsAnInternalErrorThatHidesItsReason() {
        var error = resolve(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "upstream host db-7.internal is down"));

        assertThat(error.getErrorType()).isEqualTo(ErrorType.INTERNAL_ERROR);
        assertThat(error.getExtensions()).containsEntry("code", "INTERNAL_ERROR");
        assertThat(error.getMessage()).isEqualTo("The request could not be completed.").doesNotContain("db-7");
    }

    @Test
    void anUnexpectedExceptionNeverLeaksItsMessage() {
        var error = resolve(new IllegalStateException("password=hunter2 rejected by db-7.internal"));

        assertThat(error.getErrorType()).isEqualTo(ErrorType.INTERNAL_ERROR);
        assertThat(error.getExtensions()).containsEntry("code", "INTERNAL_ERROR");
        assertThat(error.getMessage()).isEqualTo("The request could not be completed.");
        assertThat(error.toString()).doesNotContain("hunter2", "db-7");
    }
}
