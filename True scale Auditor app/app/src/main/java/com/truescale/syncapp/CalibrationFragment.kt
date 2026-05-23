package com.truescale.syncapp

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.truescale.syncapp.databinding.FragmentCalibrationBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CalibrationFragment : Fragment() {

    private var _binding: FragmentCalibrationBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCalibrationBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI()
        observeData()
    }

    private fun setupUI() {
        val mainActivity = requireActivity() as MainActivity
        
        binding.tvWelcome.text = "Welcome, ${mainActivity.getSessionUserId()}"

        // Calibration Dropdown Setup
        val weights = listOf("250gm", "500gm", "1000gm")
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, weights)
        binding.actvWeightSelection.setAdapter(adapter)

        binding.btnSyncCalibration.setOnClickListener {
             handleCalibrationSync()
        }

        binding.btnConnect.setOnClickListener {
            mainActivity.toggleConnection()
        }

        binding.btnHistory.setOnClickListener {
            Toast.makeText(requireContext(), "History feature coming soon", Toast.LENGTH_SHORT).show()
        }

        binding.btnGetLocation.setOnClickListener {
            mainActivity.handleGetLocationCommand()
        }
        
        updateLastSyncInfo()
    }
    
    private fun observeData() {
        val mainActivity = requireActivity() as MainActivity
        
        // Observe Connection State
        viewLifecycleOwner.lifecycleScope.launch {
            mainActivity.connectionStateFlow.collect { isConnected ->
                updateConnectionUI(isConnected)
            }
        }
        
        // Observe Device Name
        viewLifecycleOwner.lifecycleScope.launch {
             mainActivity.deviceNameFlow.collect { name ->
                 if (name.isNotEmpty()) {
                     binding.tvDeviceName.text = name
                     binding.tvDeviceName.visibility = View.VISIBLE
                 } else {
                     binding.tvDeviceName.visibility = View.GONE
                 }
             }
        }

        // Observe Data
        viewLifecycleOwner.lifecycleScope.launch {
            mainActivity.dataFlow.collect { data ->
                processReceivedData(data)
            }
        }
    }

    private fun updateConnectionUI(isConnected: Boolean) {
        if (isConnected) {
            binding.tvConnectionStatus.text = getString(R.string.status_connected)
            binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.success))
            binding.btnConnect.text = getString(R.string.btn_disconnect)
            binding.btnConnect.setIconResource(R.drawable.ic_bluetooth)
        } else {
            binding.tvConnectionStatus.text = getString(R.string.status_disconnected)
            binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.error))
            binding.btnConnect.text = getString(R.string.btn_connect)
            binding.btnConnect.setIconResource(R.drawable.ic_bluetooth)
        }
    }
    
    private fun processReceivedData(data: String) {
        if (data.trim().isEmpty()) return

        // Update Raw Data
        val displayData = if (data.length > 30) data.substring(0, 30) + "..." else data
        binding.tvRawData.text = "Raw Data: $displayData"

        // Check for location data
        if (data.contains("Lat:", ignoreCase = true) && data.contains("Lon:", ignoreCase = true)) {
            binding.tvLocationResult.text = data.trim()
            
            try {
                // Expected format example: Lat: 12.345, Lon: 67.890
                val latPart = data.substringAfter("Lat:", "").substringBefore(",", "").trim()
                val lonPart = data.substringAfter("Lon:", "").trim()
                
                if (latPart.isNotEmpty() && lonPart.isNotEmpty()) {
                    val lat = latPart.toDouble()
                    val lon = lonPart.toDouble()
                    
                    val bundle = Bundle().apply {
                        putFloat("latitude", lat.toFloat())
                        putFloat("longitude", lon.toFloat())
                    }
                    findNavController().navigate(R.id.action_calibration_to_map, bundle)
                }
            } catch (e: Exception) {
                // Ignore parse errors
            }
            return
        }
        
        // Parse Weight
        val parts = data.split(",")
        val weightPart = if (parts.size >= 2) parts[1] else null
        
        if (weightPart != null) {
            val weightRegex = Regex("[+-]?([0-9]*[.])?[0-9]+")
            val match = weightRegex.find(weightPart)
            if (match != null) {
                val weight = match.value.toDoubleOrNull()
                if (weight != null) {
                    binding.tvCurrentWeight.text = String.format("Current Weight: %.3f kg", weight)
                }
            }
        }
    }

    private fun handleCalibrationSync() {
        val selectedWeightStr = binding.actvWeightSelection.text.toString()
        if (selectedWeightStr.isEmpty()) {
            Toast.makeText(requireContext(), "Please select a weight first", Toast.LENGTH_SHORT).show()
            return
        }

        val targetWeight = when (selectedWeightStr) {
            "250gm" -> 0.25
            "500gm" -> 0.50
            "1000gm" -> 1.00
            else -> 0.0
        }
        
        val mainActivity = requireActivity() as MainActivity
        
        mainActivity.performCalibrationCheck(targetWeight) { success ->
            binding.tvCalibrationResult.visibility = View.VISIBLE
            if (success) {
                binding.tvCalibrationResult.text = "Success"
                binding.tvCalibrationResult.setTextColor(ContextCompat.getColor(requireContext(), R.color.success))
            } else {
                binding.tvCalibrationResult.text = "Tampered Device"
                binding.tvCalibrationResult.setTextColor(ContextCompat.getColor(requireContext(), R.color.error))
            }
        }
    }
    
    private fun updateLastSyncInfo() {
        val mainActivity = requireActivity() as MainActivity
        val lastSync = mainActivity.getLastSyncTime()
        if (lastSync > 0) {
            val date = Date(lastSync)
            val format = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
            binding.tvLastSync.text = "Last sync: " + format.format(date)
            binding.tvLastSync.visibility = View.VISIBLE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
