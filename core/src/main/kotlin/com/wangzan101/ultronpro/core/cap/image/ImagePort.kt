package com.wangzan101.ultronpro.core.cap.image

import com.wangzan101.ultronpro.core.model.GeneratedImage
import com.wangzan101.ultronpro.core.model.ImageCapabilities
import com.wangzan101.ultronpro.core.model.ImageReference
import com.wangzan101.ultronpro.core.model.ImageRequest
import com.wangzan101.ultronpro.core.model.ImageResponse

/**
 * App-side implementation of image capabilities: adjust image models, write products into the workspace, and save images in the workspace into the album.
 * The normalization of workspace paths, symbolic link checking, and file handle verification are all done by the App side; the core only recognizes paths like `/workspace/...`.
 */
interface ImagePort {
    /** The name of the currently selected image model, only used for recording. */
    val modelName: String

    /** What the current model can do; the tool rejects unsupported calls before making a request. */
    val capabilities: ImageCapabilities

    /** Send an image generation/modification request; if it fails, [com.wangzan101.ultronpro.core.model.ModelError] or [com.wangzan101.ultronpro.core.model.ImageError] will be thrown. */
    suspend fun generate(request: ImageRequest): ImageResponse

    /** Read a reference picture in the workspace; throw [com.wangzan101.ultronpro.core.model.ImageError] when the path crosses the boundary, is not a picture, or is too large. */
    suspend fun readReference(path: String): ImageReference

    /** Write an image into the workspace `/workspace/out/images/`, and return the final path and number of bytes; write it through the workspace gate, without overwriting or following links. */
    suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage

    /** Save a picture in the workspace to the album `Pictures/ULTRON-PRO`, and return the album path and content URI. */
    suspend fun saveToGallery(path: String, name: String?): SavedImage
}

/** A picture that has been written into the workspace. */
class StoredImage(val path: String, val bytes: Int, val width: Int, val height: Int)

/** A picture that has been saved in the album. */
class SavedImage(val savedAs: String, val uri: String, val bytes: Long)
