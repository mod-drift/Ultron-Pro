package com.wangzan101.ultronpro.core.cap.image

import com.wangzan101.ultronpro.core.model.GeneratedImage
import com.wangzan101.ultronpro.core.model.ImageCapabilities
import com.wangzan101.ultronpro.core.model.ImageReference
import com.wangzan101.ultronpro.core.model.ImageRequest
import com.wangzan101.ultronpro.core.model.ImageResponse

/**
 * App-side implementation of image capabilities: adjust image models, write products into the workspace, and save images from the workspace to the album.
 * Normalization of workspace paths, symbol link checks, and file handle verification are all handled by the App side; The kernel only recognizes paths like `/workspace/...`.
 */
interface ImagePort {
    /** The currently selected image model name is for recording only. */
    val modelName: String

    /** What the current model can do; The tool rejects unsupported calls before sending a request. */
    val capabilities: ImageCapabilities

    /** Send a generated/modified image request; Failed throw [com.wangzan101.ultronpro.core.model.ModelError] or [[com.wangzan101.ultronpro.core.model.ImageError]. */
    suspend fun generate(request: ImageRequest): ImageResponse

    /** Read a reference image in the workspace; Path exceeding boundaries, not an image, or too large to be discarded [com.wangzan101.ultronpro.core.model.ImageError]. */
    suspend fun readReference(path: String): ImageReference

    /** Write a graph into the workspace `/workspace/out/images/`, returning the final path and number of bytes; Write to the workspace gate, without overwriting or following links. */
    suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage

    /** Save a picture from the workspace to the album `Pictures/ULTRON-PRO`, then return the album path and content URI. */
    suspend fun saveToGallery(path: String, name: String?): SavedImage
}

/** A diagram already written into the workspace. */
class StoredImage(val path: String, val bytes: Int, val width: Int, val height: Int)

/** A picture already saved in the album. */
class SavedImage(val savedAs: String, val uri: String, val bytes: Long)
