package com.example.bookmyshow.module5;

import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Hand-written {@link ObjectProvider} for unit tests: holds an optional peer bean (or null to simulate an absent
 * module). Used instead of a Mockito mock because ObjectProvider's default methods cannot be mocked on JDK 25+
 * with the Mockito version bundled with Spring Boot 3.1.
 */
final class FixedObjectProvider<T> implements ObjectProvider<T> {

    private T instance;

    FixedObjectProvider(T instance) {
        this.instance = instance;
    }

    void set(T instance) {
        this.instance = instance;
    }

    @Override
    public T getObject() {
        if (instance == null) {
            throw new NoSuchBeanDefinitionException("No bean available in FixedObjectProvider");
        }
        return instance;
    }

    @Override
    public T getObject(Object... args) {
        return getObject();
    }

    @Override
    public T getIfAvailable() {
        return instance;
    }

    @Override
    public T getIfUnique() {
        return instance;
    }
}
