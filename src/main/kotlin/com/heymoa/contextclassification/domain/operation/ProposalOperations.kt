package com.heymoa.contextclassification.domain.operation

object ProposalOperations {
    val all: List<ProposalOperation> = listOf(
        CreateOperation,
        AmendOperation,
        CorrectOperation,
        RetractOperation,
        ResolveOperation,
        ReaffirmOperation,
    )

    private val byName = all.associateBy { it.name }

    fun byName(name: String): ProposalOperation? = byName[name]
}
