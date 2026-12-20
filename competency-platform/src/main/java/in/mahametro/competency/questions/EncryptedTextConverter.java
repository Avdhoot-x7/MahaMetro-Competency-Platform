package in.mahametro.competency.questions;

import in.mahametro.competency.core.ContentCipher;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores question text encrypted and reads it back as plain text inside the application only. */
@Converter
public class EncryptedTextConverter implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return ContentCipher.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return ContentCipher.decrypt(dbData);
    }
}
