package com.pricepulse.service;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The health check asks the database for a valid connection and never throws. */
class HealthServiceTest {

    @Test
    void workingDatabaseIsUpAndTheConnectionIsReturned() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(HealthService.DATABASE_TIMEOUT_SECONDS)).thenReturn(true);

        assertThat(new HealthService(dataSource, "1.0.0").check().status()).isEqualTo("UP");
        verify(connection).close();
    }

    @Test
    void unreachableDatabaseIsDown() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("Connection refused"));

        assertThat(new HealthService(dataSource, "1.0.0").check().database()).isEqualTo("DOWN");
    }
}
