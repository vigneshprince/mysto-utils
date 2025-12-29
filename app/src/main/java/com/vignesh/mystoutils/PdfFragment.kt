package com.vignesh.mystoutils

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.FileOutputStream
import kotlinx.coroutines.launch

class PdfFragment : Fragment(R.layout.fragment_pdf) {

  private lateinit var tvSelectedFile: TextView
  private lateinit var etPdfPassword: TextInputEditText
  private lateinit var btnSelectPdf: MaterialButton
  private lateinit var btnDecrypt: MaterialButton
  private lateinit var tvStatus: TextView

  private var selectedUri: Uri? = null
  private var selectedFileName: String = ""

  private val pickPdfLauncher =
          registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
              result.data?.data?.let { uri ->
                selectedUri = uri
                selectedFileName = getFileName(uri)
                tvSelectedFile.text = selectedFileName
                btnDecrypt.isEnabled = true
                tvStatus.text = "File selected. Enter password if required."
              }
            }
          }

  private val savePdfLauncher =
          registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
              result.data?.data?.let { uri -> processDecryption(uri) }
            }
          }

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)

    // Initialize PDFBox
    PDFBoxResourceLoader.init(requireContext())

    tvSelectedFile = view.findViewById(R.id.tvSelectedFile)
    etPdfPassword = view.findViewById(R.id.etPdfPassword)
    btnSelectPdf = view.findViewById(R.id.btnSelectPdf)
    btnDecrypt = view.findViewById(R.id.btnDecrypt)
    tvStatus = view.findViewById(R.id.tvPdfStatus)

    btnSelectPdf.setOnClickListener {
      val intent =
              Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/pdf"
              }
      pickPdfLauncher.launch(intent)
    }

    btnDecrypt.setOnClickListener {
      val uri = selectedUri
      if (uri != null) {
          val password = etPdfPassword.text.toString()
          tvStatus.text = "Verifying password..."
          btnDecrypt.isEnabled = false
          
          Thread {
              try {
                  requireContext().contentResolver.openInputStream(uri)?.use { inputStream ->
                      val document = PDDocument.load(inputStream, password)
                      document.close() // Password is correct
                  }
                  
                  // Password verified, proceed to save
                  activity?.runOnUiThread {
                      btnDecrypt.isEnabled = true
                      tvStatus.text = "Password verified. Select save location."
                      
                        val intent =
                                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                  addCategory(Intent.CATEGORY_OPENABLE)
                                  type = "application/pdf"
                                  putExtra(Intent.EXTRA_TITLE, "decrypted_${selectedFileName}")
                                }
                        savePdfLauncher.launch(intent)
                  }
              } catch (e: Exception) {
                  e.printStackTrace()
                  activity?.runOnUiThread {
                      tvStatus.text = "Incorrect Password or Error: ${e.message}"
                      Toast.makeText(requireContext(), "Auth Failed: ${e.message}", Toast.LENGTH_LONG).show()
                      btnDecrypt.isEnabled = true
                  }
              }
          }.start()
      }
    }
  }

  private fun processDecryption(outputUri: Uri) {
    val inputUri = selectedUri ?: return
    val password = etPdfPassword.text.toString()

    tvStatus.text = "Processing..."
    btnDecrypt.isEnabled = false

    // Coroutine for background work
    // Using GlobalScope for simplicity in this context, but lifecycleScope is better in production
    // Since I can't easily add lifecycle-runtime-ktx right now without more file edits, I'll use a
    // thread or similar if needed,
    // but let's assume coroutines are available since we used them in TunnelManager.
    // Actually, let's just use a Thread for absolute safety against missing deps,
    // OR better: use `viewLifecycleOwner.lifecycleScope` if available?
    // Wait, app/build.gradle.kts has `lifecycle-viewmodel-ktx` etc. so `lifecycleScope` should be
    // valid if I import it.
    // I'll stick to basic thread or generic coroutine usage.

    // Using ViewLifecycleOwner scope if possible, else GlobalScope (deprecated but works for simple
    // script)
    // I will use `kotlinx.coroutines.MainScope()` or similar if needed.
    // Let's assume standard GlobalScope.launch exists or just use a Thread.

    Thread {
              try {
                requireContext().contentResolver.openInputStream(inputUri)?.use { inputStream ->
                  val document = PDDocument.load(inputStream, password)

                  if (document.isEncrypted) {
                    document.setAllSecurityToBeRemoved(true)
                  }

                  requireContext().contentResolver.openFileDescriptor(outputUri, "w")?.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).use { outputStream ->
                      document.save(outputStream)
                    }
                  }
                  document.close()
                }

                activity?.runOnUiThread {
                  tvStatus.text = "Success! Saved to ${getFileName(outputUri)}"
                  Toast.makeText(requireContext(), "Decryption Successful", Toast.LENGTH_LONG)
                          .show()
                  btnDecrypt.isEnabled = true
                  etPdfPassword.text?.clear()
                }
              } catch (e: Exception) {
                e.printStackTrace()
                activity?.runOnUiThread {
                  tvStatus.text = "Error: ${e.message}"
                  Toast.makeText(requireContext(), "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                  btnDecrypt.isEnabled = true
                }
              }
            }
            .start()
  }

  private fun getFileName(uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
      val cursor = requireContext().contentResolver.query(uri, null, null, null, null)
      try {
        if (cursor != null && cursor.moveToFirst()) {
          val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (index >= 0) {
            result = cursor.getString(index)
          }
        }
      } finally {
        cursor?.close()
      }
    }
    if (result == null) {
      result = uri.path
      val cut = result?.lastIndexOf('/')
      if (cut != null && cut != -1) {
        result = result?.substring(cut + 1)
      }
    }
    return result ?: "unknown.pdf"
  }
}
