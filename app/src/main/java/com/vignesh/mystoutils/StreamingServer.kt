package com.vignesh.mystoutils

import android.util.Log
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder

class StreamingServer(private val rootDir: File, port: Int, private val context: android.content.Context) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        Log.d("StreamingServer", "Request: $uri")

        if (uri.startsWith("/drive/")) {
            return serveDriveFile(uri, session.headers)
        }

        val file = File(rootDir, uri)

        if (!file.exists()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found")
        }

        if (file.isDirectory) {
            return listDirectory(file, uri)
        }

        return serveFile(file, session.headers)
    }

    private fun listDirectory(dir: File, uri: String): Response {
        val sb = StringBuilder()
        sb.append("<html><body><h1>Directory: $uri</h1><ul>")

        if (uri != "/") {
            val parentPath = File(uri).parent ?: "/"
            sb.append("<li><a href=\"$parentPath\">.. [Parent]</a></li>")
        }

        val files = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
        
        for (f in files) {
            val name = f.name
            val link = if (uri == "/") "/$name" else "$uri/$name"
            val encodedLink = link.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            
            if (f.isDirectory) {
                sb.append("<li><b><a href=\"$encodedLink\">$name/</a></b></li>")
            } else {
                sb.append("<li><a href=\"$encodedLink\">$name</a> ")
                sb.append("<button onclick=\"navigator.clipboard.writeText(window.location.origin + '$encodedLink')\">Copy Link</button></li>")
            }
        }
        sb.append("</ul></body></html>")
        return newFixedLengthResponse(sb.toString())
    }

    private fun serveFile(file: File, headers: Map<String, String>): Response {
        val mime = detectMimeType(file.name)
        
        try {
            val etag = Integer.toHexString((file.absolutePath + file.lastModified() + "" + file.length()).hashCode())
            val startFrom: Long
            var endAt: Long = -1
            var range = headers["range"]
            
            val fileLen = file.length()
            if (fileLen == 0L) {
                 return newFixedLengthResponse(Response.Status.NO_CONTENT, mime, "")
            }

            if (range != null) {
                if (range.startsWith("bytes=")) {
                    range = range.substring("bytes=".length)
                    val minus = range.indexOf('-')
                    try {
                        if (minus > 0) {
                            startFrom = range.substring(0, minus).toLong()
                            val endStr = range.substring(minus + 1)
                            if (endStr.isNotEmpty()) {
                                endAt = endStr.toLong()
                            }
                        } else {
                            startFrom = range.substring(0).toLong()
                        }
                    } catch (ignored: NumberFormatException) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Bad Request")
                    }
                } else {
                    startFrom = 0
                }
            } else {
                // No Range header? Return 200 OK
                val res = newFixedLengthResponse(Response.Status.OK, mime, FileInputStream(file), fileLen)
                res.addHeader("Accept-Ranges", "bytes")
                res.addHeader("Content-Length", "$fileLen")
                res.addHeader("ETag", etag)
                return res
            }

            if (startFrom >= fileLen) {
                val res = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "")
                res.addHeader("Content-Range", "bytes */$fileLen")
                res.addHeader("ETag", etag)
                return res
            }

            if (endAt < 0) {
                endAt = fileLen - 1
            }
            
            var newLen = endAt - startFrom + 1
            if (newLen < 0) {
                newLen = 0
            }
            
            val fis = FileInputStream(file)
            fis.skip(startFrom)

            val res = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, newLen)
            res.addHeader("Accept-Ranges", "bytes")
            res.addHeader("Content-Length", "$newLen")
            res.addHeader("Content-Range", "bytes $startFrom-$endAt/$fileLen")
            res.addHeader("ETag", etag)
            return res
            
        } catch (e: IOException) {
            return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Forbidden")
        }
    }

    private fun serveDriveFile(uri: String, headers: Map<String, String>): Response {
        // URI format: /drive/FILE_ID/FILE_NAME
        val parts = uri.split("/")
        if (parts.size < 3) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Invalid Drive Path")
        
        val fileId = parts[2]
        val fileName = if (parts.size > 3) parts[3] else "video.mp4"
        val mime = detectMimeType(fileName)
        
        try {
            // Get Credential
            val account = com.google.android.gms.auth.api.signin.GoogleSignIn.getLastSignedInAccount(context)
                ?: return newFixedLengthResponse(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "Not Signed In")
            
            val credential = com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential.usingOAuth2(
                context, java.util.Collections.singleton("https://www.googleapis.com/auth/drive")
            )
            credential.selectedAccount = account.account
            
            val accessToken = try {
                credential.token
            } catch (e: Exception) {
                return newFixedLengthResponse(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "Token Error: ${e.message}")
            }

            // Construct Drive API URL
            val driveUrl = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
            val url = java.net.URL(driveUrl)
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            
            // Forward Range Header
            val range = headers["range"]
            if (range != null) {
                connection.setRequestProperty("Range", range)
            }
            
            connection.connect()
            
            val responseCode = connection.responseCode
            val contentLength = connection.contentLengthLong
            val inputStream = connection.inputStream
            
            val status = when (responseCode) {
                200 -> Response.Status.OK
                206 -> Response.Status.PARTIAL_CONTENT
                416 -> Response.Status.RANGE_NOT_SATISFIABLE
                else -> Response.Status.INTERNAL_ERROR
            }
            
            val res = newFixedLengthResponse(status, mime, inputStream, contentLength)
            
            // Forward relevant response headers
            connection.getHeaderField("Content-Range")?.let { res.addHeader("Content-Range", it) }
            connection.getHeaderField("Content-Length")?.let { res.addHeader("Content-Length", it) }
            connection.getHeaderField("Accept-Ranges")?.let { res.addHeader("Accept-Ranges", it) }
            // Ensure Accept-Ranges is set even if upstream doesn't explicitly send it (Drive usually does)
            if (res.getHeader("Accept-Ranges") == null) {
                res.addHeader("Accept-Ranges", "bytes")
            }
            
            return res
            
        } catch (e: Exception) {
            e.printStackTrace()
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Proxy Error: ${e.message}")
        }
    }

    private fun detectMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "flv" -> "video/x-flv"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "html", "htm" -> "text/html"
            "txt" -> "text/plain"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }
}
