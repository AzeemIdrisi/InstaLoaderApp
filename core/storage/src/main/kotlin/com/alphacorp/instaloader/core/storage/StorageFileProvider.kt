package com.alphacorp.instaloader.core.storage

import androidx.core.content.FileProvider

/**
 * Own subclass so the manifest entry cannot collide with another library that also
 * declares the stock androidx FileProvider.
 */
class StorageFileProvider : FileProvider()
