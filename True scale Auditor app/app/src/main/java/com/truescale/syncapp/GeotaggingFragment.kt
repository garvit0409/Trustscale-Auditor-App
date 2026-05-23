
package com.truescale.syncapp

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.truescale.syncapp.databinding.FragmentGeotaggingBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GeotaggingFragment : Fragment() {

    private var _binding: FragmentGeotaggingBinding? = null
    private val binding get() = _binding!!

    private var imageCapture: ImageCapture? = null
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var currentLocation: Location? = null
    private var savedImageUri: Uri? = null

    private val permissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.all { it.value }) {
            startCamera()
            startLocationUpdates()
        } else {
            Toast.makeText(context, "Permissions not granted by the user.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGeotaggingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireActivity())

        if (allPermissionsGranted()) {
            startCamera()
            startLocationUpdates()
        } else {
            requestPermissionLauncher.launch(permissions)
        }

        binding.btnCapture.setOnClickListener { takePhoto() }
        binding.btnRetake.setOnClickListener { retakePhoto() }
        binding.btnSave.setOnClickListener { savePhoto() }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(requireContext())

        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
                }

            imageCapture = ImageCapture.Builder().build()

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture
                )
            } catch (exc: Exception) {
                Log.e(TAG, "Use case binding failed", exc)
            }

        }, ContextCompat.getMainExecutor(requireContext()))
    }

    private fun startLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED && ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { location: Location? ->
                if (location != null) {
                    currentLocation = location
                    updateLocationUI(location)
                } else {
                    binding.tvLocationStatus.text = "Location: Unavailable"
                }
            }
    }

    private fun updateLocationUI(location: Location) {
        binding.tvLocationStatus.text = String.format(Locale.US, "Location: %.4f, %.4f", location.latitude, location.longitude)
    }

    private fun takePhoto() {
        val imageCapture = imageCapture ?: return

        val name = SimpleDateFormat(FILENAME_FORMAT, Locale.US).format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TRUESCALE")
            }
        }

        val outputOptions = ImageCapture.OutputFileOptions
            .Builder(
                requireContext().contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
            )
            .build()

        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(requireContext()),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exc.message}", exc)
                }

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    savedImageUri = output.savedUri

                    requireActivity().runOnUiThread {
                        binding.viewFinder.visibility = View.GONE
                        binding.ivCapturedImage.visibility = View.VISIBLE
                        binding.ivCapturedImage.setImageURI(savedImageUri)

                        binding.btnCapture.visibility = View.GONE
                        binding.llCaptureActions.visibility = View.VISIBLE
                        binding.btnSave.visibility = View.VISIBLE // Ensure save button is visible
                    }
                }
            }
        )
    }

    private fun retakePhoto() {
        binding.viewFinder.visibility = View.VISIBLE
        binding.ivCapturedImage.visibility = View.GONE

        binding.btnCapture.visibility = View.VISIBLE
        binding.llCaptureActions.visibility = View.GONE

        savedImageUri?.let {
            try {
                requireContext().contentResolver.delete(it, null, null)
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to delete temp image: ${e.message}", e)
            }
        }
        savedImageUri = null
    }

    private fun savePhoto() {
        if (savedImageUri == null || currentLocation == null) {
            Toast.makeText(context, "No photo or location data.", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            watermarkAndGeotagPhoto(savedImageUri!!, currentLocation!!)

            withContext(Dispatchers.Main) {
                Toast.makeText(context, "Photo saved and geotagged!", Toast.LENGTH_LONG).show()

                // Reload the ImageView to show the watermarked image
                binding.ivCapturedImage.setImageURI(null) // Clear cache
                binding.ivCapturedImage.setImageURI(savedImageUri)

                // Update UI to show only Retake button
                binding.btnSave.visibility = View.GONE
            }
        }
    }

    private suspend fun watermarkAndGeotagPhoto(uri: Uri, location: Location) {
        try {
            // 1. Get orientation and decode bitmap from URI
            val orientation = requireContext().contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL

            var originalBitmap: Bitmap? = requireContext().contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            }

            if (originalBitmap == null) {
                Log.e(TAG, "Could not decode bitmap from Uri")
                return
            }

            // 2. Rotate bitmap according to EXIF data if necessary
            val matrix = android.graphics.Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            }
            val rotatedBitmap = Bitmap.createBitmap(originalBitmap, 0, 0, originalBitmap.width, originalBitmap.height, matrix, true)
            if (rotatedBitmap != originalBitmap) {
                originalBitmap.recycle()
            }

            // 3. Fetch Address & Map
            val geocoder = Geocoder(requireContext(), Locale.getDefault())
            var fullAddress = ""
            var countryCity = ""
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(location.latitude, location.longitude, 1)
                if (addresses?.isNotEmpty() == true) {
                    val addr = addresses[0]
                    fullAddress = addr.getAddressLine(0) ?: ""
                    countryCity = "${addr.locality ?: ""}, ${addr.adminArea ?: ""}, ${addr.countryName ?: ""}"
                }
            } catch (e: Exception) {
                Log.e(TAG, "Geocoder failed", e)
            }

            val mapBitmap = getMapBitmap(location.latitude, location.longitude)

            // 4. Draw Watermark
            val watermarkBitmap = rotatedBitmap.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(watermarkBitmap)
            val textPaint = Paint().apply { color = Color.WHITE; isAntiAlias = true }
            val bgPaint = Paint().apply { color = Color.BLACK; alpha = 150 }

            val padding = watermarkBitmap.width * 0.03f
            val mapSize = watermarkBitmap.width * 0.25f
            val textSize = watermarkBitmap.width * 0.025f
            val lineSpacing = textSize * 1.5f

            val textBlockHeight = (4 * lineSpacing)
            val watermarkBoxHeight = textBlockHeight + (padding * 2)

            val bgRect = RectF(0f, watermarkBitmap.height - watermarkBoxHeight, watermarkBitmap.width.toFloat(), watermarkBitmap.height.toFloat())
            canvas.drawRect(bgRect, bgPaint)

            if (mapBitmap != null) {
                val mapRect = RectF(padding, watermarkBitmap.height - watermarkBoxHeight + padding, padding + mapSize, watermarkBitmap.height - padding)
                canvas.drawBitmap(mapBitmap, null, mapRect, null)
            }

            textPaint.textSize = textSize
            val textX = (mapBitmap?.let { mapSize + (padding * 2) } ?: padding)
            var textY = watermarkBitmap.height - watermarkBoxHeight + padding + textSize

            canvas.drawText(countryCity, textX, textY, textPaint); textY += lineSpacing
            canvas.drawText(fullAddress, textX, textY, textPaint); textY += lineSpacing
            canvas.drawText("Lat: ${String.format("%.5f", location.latitude)}  Long: ${String.format("%.5f", location.longitude)}", textX, textY, textPaint); textY += lineSpacing
            val sdf = SimpleDateFormat("dd/MM/yy hh:mm:ss a z", Locale.getDefault()).apply { timeZone = TimeZone.getDefault() }
            canvas.drawText(sdf.format(Date()), textX, textY, textPaint)

            // 5. Save modified bitmap over original URI
            requireContext().contentResolver.openOutputStream(uri, "w")?.use {
                watermarkBitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
            } ?: throw Exception("Failed to open output stream for URI")

            rotatedBitmap.recycle()
            watermarkBitmap.recycle()
            mapBitmap?.recycle()

            // 6. Write EXIF Data to URI
            requireContext().contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val finalExif = ExifInterface(pfd.fileDescriptor)
                finalExif.setLatLong(location.latitude, location.longitude)
                finalExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                finalExif.saveAttributes()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Watermarking failed", e)
        }
    }

    private fun getMapBitmap(lat: Double, lon: Double): Bitmap? {
        val apiKey = "AIzaSyA5NqZ_zosHRqzna1zTBFTeyhBsRE4EsaE"
        if (apiKey.isBlank()) {
            Log.e(TAG, "Google Maps Static API Key is missing.")
            return null
        }
        val urlString = "https://maps.googleapis.com/maps/api/staticmap?center=$lat,$lon&zoom=15&size=200x200&maptype=roadmap&markers=color:red%7C$lat,$lon&key=$apiKey"
        return try {
            val url = URL(urlString)
            val con = url.openConnection() as HttpURLConnection
            con.doInput = true
            con.connect()
            val input: InputStream = con.inputStream
            BitmapFactory.decodeStream(input)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download map image", e)
            null
        }
    }

    private fun allPermissionsGranted() = permissions.all {
        ContextCompat.checkSelfPermission(requireContext(), it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "GeotaggingFragment"
        private const val FILENAME_FORMAT = "yyyy-MM-dd-HH-mm-ss-SSS"
    }
}
