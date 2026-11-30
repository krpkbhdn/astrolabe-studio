package com.github.krpkbhdn.astrolabe.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class WebAnnotationsMigrationTest {

    @TempDir
    Path temp;

    @Test
    void itemCreatedAtV1ReadsAsElementWithEmptyLists() {
        var dataSource = new DriverManagerDataSource("jdbc:sqlite:" + temp.resolve("m.db") + "?foreign_keys=on");
        Flyway.configure().dataSource(dataSource).target("1").load().migrate();
        var jdbc = JdbcClient.create(dataSource);
        jdbc.sql("INSERT INTO project (name, path, created_at) VALUES ('p', 'x', 'now')").update();
        jdbc.sql("INSERT INTO web_review_revision (project_id, number) VALUES (1, 1)").update();
        jdbc.sql("INSERT INTO web_review_page (project_id, page_key, last_url, title) VALUES (1, 'k', 'http://a', 't')").update();
        jdbc.sql("INSERT INTO web_review_item (revision_id, page_id, n, anchor_json) VALUES (1, 1, 1, ?)")
                .param("{\"selector\":\"p\",\"xpath\":\"/p\",\"tag\":\"p\",\"rect\":{\"x\":0,\"y\":0,\"w\":1,\"h\":1}}").update();

        Flyway.configure().dataSource(dataSource).load().migrate();

        var item = new WebReviewRepository(jdbc).findItem(1).orElseThrow();
        assertThat(item.kind()).isEqualTo(WebItemKind.ELEMENT);
        assertThat(item.shapes()).isEmpty();
        assertThat(item.targets()).isEmpty();
    }
}
