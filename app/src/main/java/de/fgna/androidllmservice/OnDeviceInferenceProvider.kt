package de.fgna.androidllmservice

import android.content.Context

internal class OnDeviceInferenceProvider(
    context: Context,
    private val modelStore: ModelStore,
) : InferenceProvider {
    override val id: String = ProviderIds.ON_DEVICE
    private val runtime = LlmRuntimeProvider.get(context)

    override fun profile(): ProviderProfile {
        val model = modelStore.current()
        return ProviderProfile(
            id = id,
            label = "On-device",
            modelName = model?.displayName.orEmpty(),
            ready = model != null,
            supportsImage = true,
        )
    }

    override suspend fun generate(prompt: String): GenerationResult {
        val model = requireModel()
        return runtime.generate(model, prompt)
    }

    override suspend fun generateStreaming(prompt: String, onToken: (String) -> Unit): GenerationResult =
        runtime.generate(requireModel(), prompt, onToken = onToken)

    /** Uses a specific imported model without changing the owner's active selection. */
    suspend fun generateStreaming(modelId: String?, prompt: String, imagePath: String? = null, onToken: ((String) -> Unit)?): GenerationResult {
        val model = if (modelId.isNullOrBlank()) requireModel() else modelStore.find(modelId)
            ?: throw ProviderException(ProviderErrorCodes.UNKNOWN_MODEL, "Unknown model ID.")
        return runtime.generate(model, prompt, imagePath, onToken)
    }

    override suspend fun generateWithImage(prompt: String, imagePath: String): GenerationResult {
        val model = requireModel()
        return runtime.generate(model, prompt, imagePath)
    }

    private fun requireModel(): RegisteredModel =
        modelStore.current() ?: throw IllegalStateException("No model is imported in Android LLM Service.")
}
