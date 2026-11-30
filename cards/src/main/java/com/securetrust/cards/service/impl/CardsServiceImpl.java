package com.securetrust.cards.service.impl;

import com.securetrust.cards.constants.CardsConstants;
import com.securetrust.cards.dto.CardsDto;
import com.securetrust.cards.entity.Cards;
import com.securetrust.cards.exception.CardAlreadyExistsException;
import com.securetrust.cards.exception.ResourceNotFoundException;
import com.securetrust.cards.mapper.CardsMapper;
import com.securetrust.cards.repository.CardsRepository;
import com.securetrust.cards.service.ICardsService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.AllArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Random;

@Service
@AllArgsConstructor
public class CardsServiceImpl implements ICardsService {

    private static final Logger logger = LoggerFactory.getLogger(CardsServiceImpl.class);
    private CardsRepository cardsRepository;
    private MeterRegistry meterRegistry;

    @Override
    public void createCard(String mobileNumber) {
        Optional<Cards> optionalCards = cardsRepository.findByMobileNumber(mobileNumber);
        if (optionalCards.isPresent()) {
            logger.warn("Card already registered with mobileNumber: {}", mobileNumber);
            throw new CardAlreadyExistsException("Card already registered with given mobileNumber " + mobileNumber);
        }
        Cards newCard = cardsRepository.save(createNewCard(mobileNumber));
        logger.debug("Created new card with cardNumber: {} for mobileNumber: {}",
                newCard.getCardNumber(), mobileNumber);
        meterRegistry.counter("cards.operations", "operation", "created").increment();
    }

    private Cards createNewCard(String mobileNumber) {
        Cards newCard = new Cards();
        long randomCardNumber = 100000000000L + new Random().nextInt(900000000);
        newCard.setCardNumber(Long.toString(randomCardNumber));
        newCard.setMobileNumber(mobileNumber);
        newCard.setCardType(CardsConstants.CREDIT_CARD);
        newCard.setTotalLimit(CardsConstants.NEW_CARD_LIMIT);
        newCard.setAmountUsed(0);
        newCard.setAvailableAmount(CardsConstants.NEW_CARD_LIMIT);
        return newCard;
    }

    @Override
    public CardsDto fetchCard(String mobileNumber) {
        Cards cards = cardsRepository.findByMobileNumber(mobileNumber).orElseThrow(
                () -> new ResourceNotFoundException("Card", "mobileNumber", mobileNumber)
        );
        return CardsMapper.mapToCardsDto(cards, new CardsDto());
    }

    @Override
    public boolean updateCard(CardsDto cardsDto) {
        Cards cards = cardsRepository.findByCardNumber(cardsDto.getCardNumber()).orElseThrow(
                () -> new ResourceNotFoundException("Card", "CardNumber", cardsDto.getCardNumber()));
        CardsMapper.mapToCards(cardsDto, cards);
        cardsRepository.save(cards);
        logger.debug("Updated card with cardNumber: {}", cardsDto.getCardNumber());
        meterRegistry.counter("cards.operations", "operation", "updated").increment();
        return true;
    }

    @Override
    public boolean deleteCard(String mobileNumber) {
        Cards cards = cardsRepository.findByMobileNumber(mobileNumber).orElseThrow(
                () -> new ResourceNotFoundException("Card", "mobileNumber", mobileNumber)
        );
        cardsRepository.deleteById(cards.getCardId());
        logger.debug("Deleted card with cardNumber: {}", cards.getCardNumber());
        meterRegistry.counter("cards.operations", "operation", "deleted").increment();
        return true;
    }
}
