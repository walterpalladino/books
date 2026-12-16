package com.mongo_redis.books;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BooksApplicationTests {

	@Test
	void contextLoads() {
	}

}
