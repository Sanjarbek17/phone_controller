"""Store weights as small whole numbers and see what is lost."""
for weights in ([0.50, -1.27, 0.03, 0.90], [0.5137, -1.1904, 0.0061, 0.9042]):
    scale = max(abs(w) for w in weights) / 127   # one scale for the whole block
    stored = [round(w / scale) for w in weights]  # each fits in one byte
    back = [round(s * scale, 4) for s in stored]  # what the phone calculates with
    print(f"weights {weights}\n stored {stored}\n   back {back}\n  worst mistake {max(abs(a - b) for a, b in zip(weights, back)):.4f}\n")
