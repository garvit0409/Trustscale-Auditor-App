package com.truescale.syncapp

import android.location.Geocoder
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.truescale.syncapp.databinding.FragmentMapBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MapFragment : Fragment() {

    private var _binding: FragmentMapBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMapBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val latitude = arguments?.getFloat("latitude")?.toDouble() ?: 0.0
        val longitude = arguments?.getFloat("longitude")?.toDouble() ?: 0.0

        // Debug feedback
        if (latitude == 0.0 && longitude == 0.0) {
            Toast.makeText(requireContext(), "Warning: Location is 0,0", Toast.LENGTH_LONG).show()
        }

        binding.tvMapLocationInfo.text = "Location: $latitude, $longitude"

        val mapFragment = childFragmentManager.findFragmentById(R.id.map) as SupportMapFragment?
        mapFragment?.getMapAsync { googleMap ->
            val location = LatLng(latitude, longitude)
            
            // Add marker
            val marker = googleMap.addMarker(
                MarkerOptions()
                    .position(location)
                    .title("Device Location")
                    .snippet("$latitude, $longitude")
            )
            marker?.showInfoWindow()
            
            // Move camera
            googleMap.moveCamera(CameraUpdateFactory.newLatLngZoom(location, 15f))
            
            // Enable controls
            googleMap.uiSettings.isZoomControlsEnabled = true
            googleMap.uiSettings.isCompassEnabled = true
            googleMap.uiSettings.isMyLocationButtonEnabled = true

            // Attempt to get address
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val geocoder = Geocoder(requireContext(), Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(latitude, longitude, 1)
                    if (!addresses.isNullOrEmpty()) {
                        val address = addresses[0]
                        val addressLine = address.getAddressLine(0)
                        
                        withContext(Dispatchers.Main) {
                            if (_binding != null) {
                                binding.tvMapLocationInfo.text = "$addressLine\n($latitude, $longitude)"
                                marker?.title = addressLine
                                marker?.showInfoWindow()
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Ignore geocoding errors
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
