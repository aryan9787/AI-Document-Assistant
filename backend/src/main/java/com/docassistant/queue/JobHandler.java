package com.docassistant.queue;

public interface JobHandler {

    String getType();

    void execute(JobEntity job) throws Exception;
}
