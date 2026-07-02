package com.realillust.docs.support.dsl

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.resource
import com.epages.restdocs.apispec.ResourceSnippetParametersBuilder
import org.springframework.restdocs.mockmvc.RestDocumentationResultHandler
import org.springframework.restdocs.snippet.Snippet
import java.util.function.Function

fun documentResource(identifier: String, builder: ResourceSnippetParametersBuilder): RestDocumentationResultHandler =
    document(
        identifier,
        builder,
        null,
        null,
        Function<List<Snippet>, List<Snippet>> { snippets -> snippets },
        resource(builder.build()),
    )
